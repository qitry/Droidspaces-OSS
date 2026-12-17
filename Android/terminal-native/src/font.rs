use std::collections::HashMap;
use std::sync::Arc;

use cosmic_text::{
    Attrs, Buffer, CacheKeyFlags, Fallback, Family, FontSystem, Metrics, Shaping, Style as CTextStyle,
    Weight as CTextWeight, Wrap,
};
use etagere::{AtlasAllocator, Size};
use fontdb::{Database, Source as DbSource, Weight as DbWeight};
use parking_lot::Mutex;
use swash::scale::image::Content;
use swash::scale::{Render, ScaleContext, Source, StrikeWith};
use swash::zeno::{Angle, Format as SwashFormat, Transform};
use swash::Tag;
use unicode_script::Script;

pub const ATLAS_SIZE: u32 = 2048;

static FONT: Mutex<Option<FontEngine>> = Mutex::new(None);

pub fn lock() -> parking_lot::MutexGuard<'static, Option<FontEngine>> {
    FONT.lock()
}

pub fn with_engine<R>(f: impl FnOnce(&mut FontEngine) -> R) -> R {
    let mut guard = FONT.lock();
    let engine = guard.get_or_insert_with(FontEngine::empty);
    f(engine)
}

pub fn configure(
    regular: &str,
    bold: &str,
    italic: &str,
    bold_italic: &str,
    custom: &str,
) {
    let mut guard = FONT.lock();
    let key = format!("{regular}|{bold}|{italic}|{bold_italic}|{custom}");
    if let Some(existing) = guard.as_ref() {
        if existing.config_key == key {
            return;
        }
    }
    match FontEngine::new(regular, bold, italic, bold_italic, custom, key) {
        Ok(engine) => *guard = Some(engine),
        Err(e) => crate::log::error(&format!("font configure failed: {e}")),
    }
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct CellMetrics {
    pub cell_w: f32,
    pub cell_h: f32,
    pub ascent: f32,
}

pub fn measure_cell(font_size: f32) -> (f32, f32) {
    with_engine(|engine| {
        let m = engine.metrics(font_size);
        (m.cell_w, m.cell_h)
    })
}

#[derive(Clone, Debug)]
pub struct ShapedGlyph {
    pub font_id: fontdb::ID,
    pub font_weight: u16,
    pub glyph_id: u16,
    pub font_size: f32,
    pub x: f32,
    pub y_offset: f32,
    pub fake_italic: bool,
    pub synthetic_bold: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct AtlasGlyph {
    pub x: i32,
    pub y: i32,
    pub w: u32,
    pub h: u32,
    pub left: i32,
    pub top: i32,
    pub is_color: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct DirtyRect {
    pub seq: u64,
    pub x: i32,
    pub y: i32,
    pub w: u32,
    pub h: u32,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
struct GlyphKey {
    font_id: fontdb::ID,
    font_weight: u16,
    glyph_id: u16,
    size_bits: u32,
    fake_italic: bool,
    synthetic_bold: bool,
}

#[derive(Clone, PartialEq, Eq, Hash)]
struct ShapeKey {
    text: String,
    bold: bool,
    italic: bool,
    size_bits: u32,
}

struct FontFallback {
    common: &'static [&'static str],
}

const COMMON_FALLBACKS: &[&str] = &[
    "Noto Sans Mono CJK SC",
    "Noto Sans Mono CJK JP",
    "Noto Sans CJK SC",
    "Noto Sans CJK JP",
    "Noto Sans SC",
    "Noto Sans Symbols",
    "Noto Sans Symbols 2",
    "Noto Color Emoji",
    "Droid Sans Fallback",
    "DejaVu Sans",
    "DejaVu Sans Mono",
    "Roboto",
    "Roboto Mono",
];

impl Fallback for FontFallback {
    fn common_fallback(&self) -> &[&'static str] {
        self.common
    }

    fn forbidden_fallback(&self) -> &[&'static str] {
        &[]
    }

    fn script_fallback(&self, _script: Script, _locale: &str) -> &[&'static str] {
        &[]
    }
}

pub struct FontEngine {
    config_key: String,
    font_system: FontSystem,
    primary_family: String,
    regular_id: fontdb::ID,
    buffer: Buffer,
    shape_cache: HashMap<ShapeKey, Vec<ShapedGlyph>>,
    metrics_cache: Option<(u32, CellMetrics)>,
    scale_ctx: ScaleContext,
    atlas: AtlasAllocator,
    atlas_data: Vec<u8>,
    glyphs: HashMap<GlyphKey, AtlasGlyph>,
    dirty: std::collections::VecDeque<DirtyRect>,
    dirty_base_seq: u64,
    seq: u64,
}

fn load_bytes_source(path: &str) -> Option<DbSource> {
    if path.is_empty() {
        return None;
    }
    let data = std::fs::read(path).ok()?;
    Some(DbSource::Binary(Arc::new(data)))
}

fn system_font_dirs() -> &'static [&'static str] {
    #[cfg(target_os = "android")]
    {
        &[
            "/system/fonts",
            "/product/fonts",
            "/system/product/fonts",
            "/system_ext/fonts",
            "/vendor/fonts",
        ]
    }
    #[cfg(not(target_os = "android"))]
    {
        &["/usr/share/fonts", "/usr/local/share/fonts"]
    }
}

impl FontEngine {
    pub fn empty() -> Self {
        let db = Database::new();
        let font_system = FontSystem::new_with_locale_and_db_and_fallback(
            "en-US".to_string(),
            db,
            FontFallback {
                common: COMMON_FALLBACKS,
            },
        );
        Self {
            config_key: String::new(),
            font_system,
            primary_family: String::new(),
            regular_id: fontdb::ID::dummy(),
            buffer: Buffer::new_empty(Metrics::new(16.0, 20.0)),
            shape_cache: HashMap::new(),
            metrics_cache: None,
            scale_ctx: ScaleContext::new(),
            atlas: AtlasAllocator::new(Size::new(ATLAS_SIZE as i32, ATLAS_SIZE as i32)),
            atlas_data: vec![0u8; (ATLAS_SIZE * ATLAS_SIZE * 4) as usize],
            glyphs: HashMap::new(),
            dirty: std::collections::VecDeque::new(),
            dirty_base_seq: 0,
            seq: 1,
        }
    }

    fn new(
        regular: &str,
        bold: &str,
        italic: &str,
        bold_italic: &str,
        custom: &str,
        config_key: String,
    ) -> Result<Self, String> {
        let mut db = Database::new();
        db.set_monospace_family("monospace");
        db.set_sans_serif_family("sans-serif");
        db.set_serif_family("serif");

        for dir in system_font_dirs() {
            if std::path::Path::new(dir).is_dir() {
                db.load_fonts_dir(dir);
            }
        }

        let mut regular_id = None;
        let mut bold_id = None;
        let mut italic_id = None;
        let mut bold_italic_id = None;

        if let Some(src) = load_bytes_source(custom) {
            let ids = db.load_font_source(src);
            if let Some(&id) = ids.first() {
                regular_id = Some(id);
                bold_id = Some(id);
                italic_id = Some(id);
                bold_italic_id = Some(id);
            }
        }

        if regular_id.is_none() {
            if let Some(src) = load_bytes_source(regular) {
                regular_id = db.load_font_source(src).first().copied();
            }
        }
        if bold_id.is_none() {
            if let Some(src) = load_bytes_source(bold) {
                bold_id = db.load_font_source(src).first().copied();
            }
        }
        if italic_id.is_none() {
            if let Some(src) = load_bytes_source(italic) {
                italic_id = db.load_font_source(src).first().copied();
            }
        }
        if bold_italic_id.is_none() {
            if let Some(src) = load_bytes_source(bold_italic) {
                bold_italic_id = db.load_font_source(src).first().copied();
            }
        }

        let explicit_id = regular_id.or(bold_id).or(italic_id).or(bold_italic_id);
        let regular_id = explicit_id.or_else(|| {
            let fallback = db
                .faces()
                .find(|face| face.monospaced)
                .or_else(|| db.faces().next())
                .map(|face| face.id);
            if fallback.is_some() {
                crate::log::warn("configured fonts missing, falling back to a system font");
            }
            fallback
        });
        let Some(regular_id) = regular_id else {
            return Err("no usable font loaded".to_string());
        };

        let primary_family = db
            .face(regular_id)
            .and_then(|f| f.families.first())
            .map(|(name, _)| name.clone())
            .unwrap_or_else(|| "monospace".to_string());
        db.set_monospace_family(primary_family.clone());

        let font_system = FontSystem::new_with_locale_and_db_and_fallback(
            "en-US".to_string(),
            db,
            FontFallback {
                common: COMMON_FALLBACKS,
            },
        );

        Ok(Self {
            config_key,
            font_system,
            primary_family,
            regular_id,
            buffer: Buffer::new_empty(Metrics::new(16.0, 20.0)),
            shape_cache: HashMap::new(),
            metrics_cache: None,
            scale_ctx: ScaleContext::new(),
            atlas: AtlasAllocator::new(Size::new(ATLAS_SIZE as i32, ATLAS_SIZE as i32)),
            atlas_data: vec![0u8; (ATLAS_SIZE * ATLAS_SIZE * 4) as usize],
            glyphs: HashMap::new(),
            dirty: std::collections::VecDeque::new(),
            dirty_base_seq: 0,
            seq: 1,
        })
    }

    pub fn atlas_size(&self) -> u32 {
        ATLAS_SIZE
    }

    pub fn atlas_data(&self) -> &[u8] {
        &self.atlas_data
    }

    pub fn metrics(&mut self, font_size: f32) -> CellMetrics {
        let size = font_size.max(1.0);
        let bits = size.to_bits();
        if let Some((cached_bits, m)) = self.metrics_cache {
            if cached_bits == bits {
                return m;
            }
        }

        let mut m = CellMetrics {
            cell_w: (size * 0.6).max(1.0),
            cell_h: (size * 1.2).max(1.0),
            ascent: size * 0.9,
        };

        if let Some(font) = self.font_system.get_font(self.regular_id, DbWeight::NORMAL) {
            let swash_font = font.as_swash();
            let fm = swash_font.metrics(&[]).scale(size);
            let ascent = fm.ascent.max(1.0);
            let descent = fm.descent.max(0.0);
            let cell_h = (ascent + descent).ceil().max(1.0);
            let gm = swash_font.glyph_metrics(&[]).scale(size);
            let charmap = swash_font.charmap();
            let gid = charmap.map('m');
            let advance = if gid != 0 {
                gm.advance_width(gid)
            } else {
                gm.advance_width(charmap.map('0'))
            };
            let cell_w = if advance > 0.5 {
                advance.round().max(1.0)
            } else {
                (size * 0.6).round().max(1.0)
            };
            m = CellMetrics {
                cell_w,
                cell_h,
                ascent,
            };
        }
        self.metrics_cache = Some((bits, m));
        m
    }

    pub fn shape(&mut self, text: &str, bold: bool, italic: bool, font_size: f32) -> Vec<ShapedGlyph> {
        let size = font_size.max(1.0);
        let key = ShapeKey {
            text: text.to_string(),
            bold,
            italic,
            size_bits: size.to_bits(),
        };
        if let Some(hit) = self.shape_cache.get(&key) {
            return hit.clone();
        }
        if self.shape_cache.len() > 4096 {
            self.shape_cache.clear();
        }

        let cell_h = self.metrics(size).cell_h;
        let attrs = Attrs::new()
            .family(Family::Name(&self.primary_family))
            .weight(if bold { CTextWeight::BOLD } else { CTextWeight::NORMAL })
            .style(if italic { CTextStyle::Italic } else { CTextStyle::Normal });

        self.buffer.set_metrics(Metrics::new(size, cell_h.max(1.0)));
        self.buffer.set_size(Some(1_000_000.0), None);
        self.buffer.set_wrap(Wrap::None);
        self.buffer.set_text(text, &attrs, Shaping::Advanced, None);
        self.buffer.shape_until_scroll(&mut self.font_system, false);

        let mut out = Vec::new();
        for run in self.buffer.layout_runs() {
            for g in run.glyphs {
                let fake_italic = g.cache_key_flags.contains(CacheKeyFlags::FAKE_ITALIC);
                let face_weight = self
                    .font_system
                    .db()
                    .face(g.font_id)
                    .map(|f| f.weight.0)
                    .unwrap_or(400);
                let synthetic_bold = bold && face_weight < 600;
                out.push(ShapedGlyph {
                    font_id: g.font_id,
                    font_weight: if bold { 700 } else { g.font_weight.0 },
                    glyph_id: g.glyph_id,
                    font_size: g.font_size,
                    x: g.x + g.font_size * g.x_offset,
                    y_offset: g.y_offset,
                    fake_italic,
                    synthetic_bold,
                });
            }
            break;
        }

        self.shape_cache.insert(key, out.clone());
        out
    }

    fn clear_atlas(&mut self) {
        self.atlas.clear();
        self.atlas_data.fill(0);
        self.glyphs.clear();
        self.dirty.clear();
        self.seq = self.seq.wrapping_add(1);
        self.dirty_base_seq = self.seq;
    }

    pub fn ensure_glyph(&mut self, glyph: &ShapedGlyph) -> Option<AtlasGlyph> {
        let key = GlyphKey {
            font_id: glyph.font_id,
            font_weight: glyph.font_weight,
            glyph_id: glyph.glyph_id,
            size_bits: glyph.font_size.to_bits(),
            fake_italic: glyph.fake_italic,
            synthetic_bold: glyph.synthetic_bold,
        };
        if let Some(hit) = self.glyphs.get(&key) {
            return Some(*hit);
        }

        let image = self.rasterize(glyph)?;
        let width = image.placement.width;
        let height = image.placement.height;

        let mut atlas_glyph = AtlasGlyph {
            x: 0,
            y: 0,
            w: width,
            h: height,
            left: image.placement.left,
            top: image.placement.top,
            is_color: image.is_color,
        };

        if width == 0 || height == 0 {
            self.glyphs.insert(key, atlas_glyph);
            return Some(atlas_glyph);
        }

        let pad_w = (width + 2) as i32;
        let pad_h = (height + 2) as i32;
        let allocation = match self.atlas.allocate(Size::new(pad_w, pad_h)) {
            Some(a) => a,
            None => {
                self.clear_atlas();
                self.atlas.allocate(Size::new(pad_w, pad_h))?
            }
        };

        let ox = allocation.rectangle.min.x + 1;
        let oy = allocation.rectangle.min.y + 1;
        atlas_glyph.x = ox;
        atlas_glyph.y = oy;

        let dst_stride = (ATLAS_SIZE * 4) as usize;
        let src_stride = (width * 4) as usize;
        for row in 0..height as usize {
            let dst_off = (oy as usize + row) * dst_stride + ox as usize * 4;
            let src_off = row * src_stride;
            let dst_end = dst_off + src_stride;
            if dst_end <= self.atlas_data.len() && src_off + src_stride <= image.rgba.len() {
                self.atlas_data[dst_off..dst_end]
                    .copy_from_slice(&image.rgba[src_off..src_off + src_stride]);
            }
        }

        self.seq = self.seq.wrapping_add(1);
        self.dirty.push_back(DirtyRect {
            seq: self.seq,
            x: allocation.rectangle.min.x,
            y: allocation.rectangle.min.y,
            w: pad_w as u32,
            h: pad_h as u32,
        });
        while self.dirty.len() > 2048 {
            self.dirty.pop_front();
            if let Some(front) = self.dirty.front() {
                self.dirty_base_seq = front.seq;
            }
        }

        self.glyphs.insert(key, atlas_glyph);
        Some(atlas_glyph)
    }

    pub fn dirty_since(&self, uploaded_seq: u64) -> (bool, Vec<DirtyRect>, u64) {
        if uploaded_seq < self.dirty_base_seq {
            return (true, Vec::new(), self.seq);
        }
        let rects: Vec<DirtyRect> = self
            .dirty
            .iter()
            .filter(|r| r.seq > uploaded_seq)
            .copied()
            .collect();
        (false, rects, self.seq)
    }

    fn rasterize(&mut self, glyph: &ShapedGlyph) -> Option<RasterImage> {
        let font = self
            .font_system
            .get_font(glyph.font_id, DbWeight(glyph.font_weight))?;
        let swash_font = font.as_swash();

        let mut builder = self.scale_ctx.builder(swash_font).size(glyph.font_size).hint(true);
        let wght_tag = Tag::from_be_bytes(*b"wght");
        if let Some(var) = swash_font.variations().find_by_tag(wght_tag) {
            let value = (glyph.font_weight as f32).clamp(var.min_value(), var.max_value());
            let coords: Vec<i16> = swash_font
                .variations()
                .normalized_coords([(wght_tag, value)])
                .collect();
            builder = builder.normalized_coords(coords);
        }
        let mut scaler = builder.build();

        let sources = [
            Source::ColorOutline(0),
            Source::ColorBitmap(StrikeWith::BestFit),
            Source::Outline,
            Source::Bitmap(StrikeWith::BestFit),
        ];
        let mut render = Render::new(&sources);
        render.format(SwashFormat::Alpha);
        if glyph.fake_italic {
            render.transform(Some(Transform::skew(
                Angle::from_degrees(14.0),
                Angle::from_degrees(0.0),
            )));
        }
        if glyph.synthetic_bold {
            render.embolden((glyph.font_size * 0.035).max(0.5));
        }

        let image = render.render(&mut scaler, glyph.glyph_id)?;
        let width = image.placement.width;
        let height = image.placement.height;
        let pixel_count = (width * height) as usize;
        let mut rgba = Vec::with_capacity(pixel_count * 4);

        match image.content {
            Content::Mask => {
                rgba.resize(pixel_count * 4, 0);
                for i in 0..pixel_count {
                    let a = image.data.get(i).copied().unwrap_or(0);
                    rgba[i * 4] = 255;
                    rgba[i * 4 + 1] = 255;
                    rgba[i * 4 + 2] = 255;
                    rgba[i * 4 + 3] = a;
                }
            }
            Content::Color | Content::SubpixelMask => {
                let premultiplied = matches!(image.source, Source::ColorOutline(_));
                rgba.resize(pixel_count * 4, 0);
                for i in 0..pixel_count {
                    let r = image.data.get(i * 4).copied().unwrap_or(0);
                    let g = image.data.get(i * 4 + 1).copied().unwrap_or(0);
                    let b = image.data.get(i * 4 + 2).copied().unwrap_or(0);
                    let a = image.data.get(i * 4 + 3).copied().unwrap_or(0);
                    if premultiplied && a > 0 && a < 255 {
                        rgba[i * 4] = ((r as u32 * 255) / a as u32).min(255) as u8;
                        rgba[i * 4 + 1] = ((g as u32 * 255) / a as u32).min(255) as u8;
                        rgba[i * 4 + 2] = ((b as u32 * 255) / a as u32).min(255) as u8;
                    } else {
                        rgba[i * 4] = r;
                        rgba[i * 4 + 1] = g;
                        rgba[i * 4 + 2] = b;
                    }
                    rgba[i * 4 + 3] = a;
                }
            }
        }

        Some(RasterImage {
            placement: image.placement,
            rgba,
            is_color: !matches!(image.content, Content::Mask),
        })
    }
}

struct RasterImage {
    placement: swash::zeno::Placement,
    rgba: Vec<u8>,
    is_color: bool,
}

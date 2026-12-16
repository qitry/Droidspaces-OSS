#[derive(Clone, Copy, Debug, Default)]
pub struct CursorData {
    pub x: u16,
    pub y: u16,
    /// 0 block, 1 bar, 2 underline, 3 hollow block
    pub style: u8,
    pub visible: bool,
    pub blinking: bool,
    pub color: [u8; 3],
}

#[derive(Clone, Copy, Debug, Default)]
pub struct CellData {
    pub cluster_off: u32,
    pub cluster_len: u16,
    pub fg: [u8; 3],
    pub bg: [u8; 3],
    pub deco: [u8; 3],
    pub flags: u16,
    /// 0 = spacer (skip), 1 = narrow, 2 = wide
    pub width: u8,
}

pub const FLAG_BOLD: u16 = 1 << 0;
pub const FLAG_ITALIC: u16 = 1 << 1;
pub const FLAG_FAINT: u16 = 1 << 2;
pub const FLAG_STRIKE: u16 = 1 << 3;
pub const FLAG_OVERLINE: u16 = 1 << 4;

/// Underline kind sits in bits 6..9: 0 none, 1 single, 2 double, 3 curly, 4 dotted, 5 dashed.
pub fn underline_kind(flags: u16) -> u8 {
    ((flags >> 6) & 0x7) as u8
}

#[derive(Clone, Debug)]
pub struct Frame {
    pub cols: u16,
    pub rows: u16,
    pub default_bg: [u8; 3],
    pub default_fg: [u8; 3],
    pub cursor: Option<CursorData>,
    pub cells: Vec<CellData>,
    pub clusters: String,
    pub mouse_tracking: bool,
    pub alt_screen: bool,
}

impl Frame {
    pub fn cell(&self, x: u16, y: u16) -> Option<&CellData> {
        if x >= self.cols || y >= self.rows {
            return None;
        }
        self.cells.get(y as usize * self.cols as usize + x as usize)
    }

    pub fn cluster(&self, cell: &CellData) -> &str {
        let start = cell.cluster_off as usize;
        let end = start + cell.cluster_len as usize;
        if end <= self.clusters.len() {
            &self.clusters[start..end]
        } else {
            ""
        }
    }
}

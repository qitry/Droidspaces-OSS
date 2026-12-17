use std::collections::HashMap;
use std::ffi::c_void;
#[cfg(target_os = "android")]
use std::ptr::NonNull;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};

use bytemuck::{Pod, Zeroable};
#[cfg(target_os = "android")]
use raw_window_handle::{
    AndroidDisplayHandle, AndroidNdkWindowHandle, DisplayHandle, HasDisplayHandle,
};
use wgpu::{
    AddressMode, BindGroup, BindGroupDescriptor, BindGroupEntry, BindGroupLayoutDescriptor,
    BindGroupLayoutEntry, BindingResource, BindingType, BlendState, Buffer, BufferBindingType,
    BufferDescriptor, BufferUsages, Color, ColorTargetState, ColorWrites, CommandEncoderDescriptor,
    Device, Extent3d, FilterMode, FragmentState, Instance, LoadOp, MultisampleState, Operations,
    PipelineLayout, PipelineLayoutDescriptor, PrimitiveState, Queue, RenderPassColorAttachment,
    RenderPassDescriptor, RenderPipeline, RenderPipelineDescriptor, SamplerBindingType,
    SamplerDescriptor, ShaderModuleDescriptor, ShaderSource, ShaderStages, StoreOp, Surface,
    SurfaceConfiguration, SurfaceTexture, TexelCopyBufferLayout, TexelCopyTextureInfo, Texture,
    TextureAspect, TextureDescriptor, TextureDimension, TextureFormat, TextureSampleType,
    TextureUsages, TextureViewDescriptor, TextureViewDimension, VertexAttribute,
    VertexBufferLayout, VertexFormat, VertexState, VertexStepMode,
};
use wgpu::{
    Backends, DeviceDescriptor, ExperimentalFeatures, InstanceDescriptor, InstanceFlags,
    MemoryHints, RequestAdapterOptions, Trace,
};
#[cfg(target_os = "android")]
use wgpu::{CompositeAlphaMode, PresentMode, SurfaceTargetUnsafe};

use crate::frame::{FLAG_BOLD, FLAG_ITALIC, FLAG_OVERLINE, FLAG_STRIKE, Frame, underline_kind};
use crate::vt::Session;

static GPU: parking_lot::Mutex<Option<Gpu>> = parking_lot::Mutex::new(None);

#[repr(C)]
#[derive(Clone, Copy, Debug, Pod, Zeroable)]
struct InstanceData {
    rect: [f32; 4],
    uv: [f32; 4],
    color: [f32; 4],
    params: [f32; 4],
}

#[repr(C)]
#[derive(Clone, Copy, Debug, Pod, Zeroable)]
struct Uniforms {
    screen: [f32; 4],
}

struct Gpu {
    instance: Instance,
    adapter: wgpu::Adapter,
    device: Device,
    queue: Queue,
    lost: Arc<AtomicBool>,
    atlas_texture: Texture,
    pipeline_layout: PipelineLayout,
    pipelines: HashMap<TextureFormat, RenderPipeline>,
    bind_group: BindGroup,
    uniform_buffer: Buffer,
    vertex_buffer: Buffer,
    vertex_capacity: usize,
    uploaded_seq: u64,
    surfaces: HashMap<u64, SurfaceState>,
}

struct SurfaceState {
    surface: Surface<'static>,
    config: SurfaceConfiguration,
    width: u32,
    height: u32,
    last_gen: u64,
    last_blink: bool,
    last_font_bits: u32,
    needs_full: bool,
    invalid: bool,
    logged_first: bool,
}

#[cfg(target_os = "android")]
#[derive(Debug)]
struct AndroidDisplay;

#[cfg(target_os = "android")]
impl HasDisplayHandle for AndroidDisplay {
    fn display_handle(&self) -> Result<DisplayHandle<'_>, raw_window_handle::HandleError> {
        Ok(DisplayHandle::android())
    }
}

const SHADER: &str = r#"
struct Uniforms {
    screen: vec4<f32>,
};

@group(0) @binding(0) var<uniform> u: Uniforms;
@group(0) @binding(1) var atlas_tex: texture_2d<f32>;
@group(0) @binding(2) var atlas_samp: sampler;

struct VertexIn {
    @location(0) rect: vec4<f32>,
    @location(1) uv: vec4<f32>,
    @location(2) color: vec4<f32>,
    @location(3) params: vec4<f32>,
};

struct VertexOut {
    @builtin(position) pos: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(1) color: vec4<f32>,
    @location(2) mode: f32,
};

@vertex
fn vs(@builtin(vertex_index) vid: u32, inst: VertexIn) -> VertexOut {
    var corners = array<vec2<f32>, 6>(
        vec2<f32>(0.0, 0.0),
        vec2<f32>(1.0, 0.0),
        vec2<f32>(0.0, 1.0),
        vec2<f32>(0.0, 1.0),
        vec2<f32>(1.0, 0.0),
        vec2<f32>(1.0, 1.0),
    );
    let c = corners[vid];
    let px = inst.rect.x + c.x * inst.rect.z;
    let py = inst.rect.y + c.y * inst.rect.w;
    let ndc_x = px / u.screen.x * 2.0 - 1.0;
    let ndc_y = 1.0 - py / u.screen.y * 2.0;
    var out: VertexOut;
    out.pos = vec4<f32>(ndc_x, ndc_y, 0.0, 1.0);
    out.uv = vec2<f32>(mix(inst.uv.x, inst.uv.z, c.x), mix(inst.uv.y, inst.uv.w, c.y));
    out.color = inst.color;
    out.mode = inst.params.x;
    return out;
}

@fragment
fn fs(in: VertexOut) -> @location(0) vec4<f32> {
    if (in.mode < 0.5) {
        return in.color;
    }
    let t = textureSample(atlas_tex, atlas_samp, in.uv);
    if (in.mode < 1.5) {
        return vec4<f32>(in.color.rgb, in.color.a * t.a);
    }
    return vec4<f32>(t.rgb, t.a * in.color.a);
}
"#;

fn rgba(color: [u8; 3], alpha: f32) -> [f32; 4] {
    [
        color[0] as f32 / 255.0,
        color[1] as f32 / 255.0,
        color[2] as f32 / 255.0,
        alpha,
    ]
}

fn block_on<F: std::future::Future>(future: F) -> F::Output {
    use std::sync::{Condvar, Mutex as StdMutex};
    use std::task::{Context, Poll, Wake, Waker};

    struct Signal {
        state: StdMutex<bool>,
        cv: Condvar,
    }
    impl Wake for Signal {
        fn wake(self: Arc<Self>) {
            self.wake_by_ref();
        }
        fn wake_by_ref(self: &Arc<Self>) {
            let mut g = self.state.lock().unwrap();
            *g = true;
            self.cv.notify_all();
        }
    }

    let signal = Arc::new(Signal {
        state: StdMutex::new(false),
        cv: Condvar::new(),
    });
    let waker = Waker::from(signal.clone());
    let mut cx = Context::from_waker(&waker);
    let mut future = std::pin::pin!(future);
    loop {
        match future.as_mut().poll(&mut cx) {
            Poll::Ready(v) => return v,
            Poll::Pending => {
                let mut g = signal.state.lock().unwrap();
                while !*g {
                    g = signal.cv.wait(g).unwrap();
                }
                *g = false;
            }
        }
    }
}

fn create_pipeline(
    device: &Device,
    layout: &PipelineLayout,
    format: TextureFormat,
) -> RenderPipeline {
    let module = device.create_shader_module(ShaderModuleDescriptor {
        label: Some("droidspaces-terminal-shader"),
        source: ShaderSource::Wgsl(SHADER.into()),
    });

    let attributes = [
        VertexAttribute {
            format: VertexFormat::Float32x4,
            offset: 0,
            shader_location: 0,
        },
        VertexAttribute {
            format: VertexFormat::Float32x4,
            offset: 16,
            shader_location: 1,
        },
        VertexAttribute {
            format: VertexFormat::Float32x4,
            offset: 32,
            shader_location: 2,
        },
        VertexAttribute {
            format: VertexFormat::Float32x4,
            offset: 48,
            shader_location: 3,
        },
    ];

    device.create_render_pipeline(&RenderPipelineDescriptor {
        label: Some("droidspaces-terminal-pipeline"),
        layout: Some(layout),
        vertex: VertexState {
            module: &module,
            entry_point: Some("vs"),
            compilation_options: Default::default(),
            buffers: &[Some(VertexBufferLayout {
                array_stride: std::mem::size_of::<InstanceData>() as u64,
                step_mode: VertexStepMode::Instance,
                attributes: &attributes,
            })],
        },
        primitive: PrimitiveState::default(),
        depth_stencil: None,
        multisample: MultisampleState::default(),
        fragment: Some(FragmentState {
            module: &module,
            entry_point: Some("fs"),
            compilation_options: Default::default(),
            targets: &[Some(ColorTargetState {
                format,
                blend: Some(BlendState {
                    color: wgpu::BlendComponent {
                        src_factor: wgpu::BlendFactor::SrcAlpha,
                        dst_factor: wgpu::BlendFactor::OneMinusSrcAlpha,
                        operation: wgpu::BlendOperation::Add,
                    },
                    alpha: wgpu::BlendComponent {
                        src_factor: wgpu::BlendFactor::One,
                        dst_factor: wgpu::BlendFactor::OneMinusSrcAlpha,
                        operation: wgpu::BlendOperation::Add,
                    },
                }),
                write_mask: ColorWrites::ALL,
            })],
        }),
        multiview_mask: None,
        cache: None,
    })
}

fn is_device_loss_text(text: &str) -> bool {
    ["Parent device is lost", "Device Lost", "device is lost"]
        .iter()
        .any(|marker| text.contains(marker))
}

fn log_gpu_error(error: &wgpu::Error, lost: &Arc<AtomicBool>) {
    let detail = format!("{error:?}");
    if is_device_loss_text(&detail) {
        lost.store(true, Ordering::Release);
    }
    crate::log::error(&format!("wgpu error: {detail}"));
}

fn init_gpu() -> Result<Gpu, String> {
    let instance = new_instance();
    let adapter = block_on(instance.request_adapter(&RequestAdapterOptions {
        power_preference: wgpu::PowerPreference::None,
        force_fallback_adapter: false,
        compatible_surface: None,
        apply_limit_buckets: false,
    }))
    .map_err(|e| format!("request_adapter failed: {e:?}"))?;
    let info = adapter.get_info();
    crate::log::info(&format!(
        "adapter backend={:?} type={:?} name={}",
        info.backend, info.device_type, info.name
    ));

    let desc = DeviceDescriptor {
        label: Some("droidspaces-terminal-device"),
        required_features: wgpu::Features::empty(),
        required_limits: adapter.limits(),
        default_queue: wgpu::QueueDescriptor {
            label: Some("droidspaces-terminal-queue"),
        },
        experimental_features: ExperimentalFeatures::disabled(),
        memory_hints: MemoryHints::default(),
        trace: Trace::Off,
    };
    let (device, queue) = block_on(adapter.request_device(&desc))
        .map_err(|e| format!("request_device failed: {e:?}"))?;

    let lost = Arc::new(AtomicBool::new(false));
    let lost_cb = lost.clone();
    device.set_device_lost_callback(move |reason, message| {
        lost_cb.store(true, Ordering::Release);
        crate::log::error(&format!("wgpu device lost: {reason:?}: {message}"));
    });
    let lost_err = lost.clone();
    device.on_uncaptured_error(Arc::new(move |error| {
        log_gpu_error(&error, &lost_err);
    }));

    Ok(init_gpu_resources(instance, adapter, device, queue, lost))
}

#[cfg(target_os = "android")]
fn new_instance() -> Instance {
    Instance::new(InstanceDescriptor {
        backends: Backends::VULKAN,
        flags: InstanceFlags::DISCARD_HAL_LABELS,
        memory_budget_thresholds: Default::default(),
        backend_options: Default::default(),
        display: Some(Box::new(AndroidDisplay)),
    })
}

#[cfg(not(target_os = "android"))]
fn new_instance() -> Instance {
    Instance::new(InstanceDescriptor {
        backends: Backends::VULKAN,
        flags: InstanceFlags::DISCARD_HAL_LABELS,
        memory_budget_thresholds: Default::default(),
        backend_options: Default::default(),
        display: None,
    })
}

fn init_gpu_resources(
    instance: Instance,
    adapter: wgpu::Adapter,
    device: Device,
    queue: Queue,
    lost: Arc<AtomicBool>,
) -> Gpu {
    let atlas_texture = device.create_texture(&TextureDescriptor {
        label: Some("droidspaces-terminal-atlas"),
        size: Extent3d {
            width: crate::font::ATLAS_SIZE,
            height: crate::font::ATLAS_SIZE,
            depth_or_array_layers: 1,
        },
        mip_level_count: 1,
        sample_count: 1,
        dimension: TextureDimension::D2,
        format: TextureFormat::Rgba8Unorm,
        usage: TextureUsages::TEXTURE_BINDING | TextureUsages::COPY_DST,
        view_formats: &[],
        texture_binding_view_dimension: None,
    });
    let atlas_view = atlas_texture.create_view(&TextureViewDescriptor::default());

    let sampler = device.create_sampler(&SamplerDescriptor {
        label: Some("droidspaces-terminal-sampler"),
        address_mode_u: AddressMode::ClampToEdge,
        address_mode_v: AddressMode::ClampToEdge,
        address_mode_w: AddressMode::ClampToEdge,
        mag_filter: FilterMode::Linear,
        min_filter: FilterMode::Linear,
        mipmap_filter: wgpu::MipmapFilterMode::Nearest,
        ..Default::default()
    });

    let uniform_buffer = device.create_buffer(&BufferDescriptor {
        label: Some("droidspaces-terminal-uniforms"),
        size: std::mem::size_of::<Uniforms>() as u64,
        usage: BufferUsages::UNIFORM | BufferUsages::COPY_DST,
        mapped_at_creation: false,
    });

    let bind_group_layout = device.create_bind_group_layout(&BindGroupLayoutDescriptor {
        label: Some("droidspaces-terminal-bgl"),
        entries: &[
            BindGroupLayoutEntry {
                binding: 0,
                visibility: ShaderStages::VERTEX_FRAGMENT,
                ty: BindingType::Buffer {
                    ty: BufferBindingType::Uniform,
                    has_dynamic_offset: false,
                    min_binding_size: None,
                },
                count: None,
            },
            BindGroupLayoutEntry {
                binding: 1,
                visibility: ShaderStages::FRAGMENT,
                ty: BindingType::Texture {
                    sample_type: TextureSampleType::Float { filterable: true },
                    view_dimension: TextureViewDimension::D2,
                    multisampled: false,
                },
                count: None,
            },
            BindGroupLayoutEntry {
                binding: 2,
                visibility: ShaderStages::FRAGMENT,
                ty: BindingType::Sampler(SamplerBindingType::Filtering),
                count: None,
            },
        ],
    });

    let pipeline_layout = device.create_pipeline_layout(&PipelineLayoutDescriptor {
        label: Some("droidspaces-terminal-pl"),
        bind_group_layouts: &[Some(&bind_group_layout)],
        immediate_size: 0,
    });

    let bind_group = device.create_bind_group(&BindGroupDescriptor {
        label: Some("droidspaces-terminal-bg"),
        layout: &bind_group_layout,
        entries: &[
            BindGroupEntry {
                binding: 0,
                resource: uniform_buffer.as_entire_binding(),
            },
            BindGroupEntry {
                binding: 1,
                resource: BindingResource::TextureView(&atlas_view),
            },
            BindGroupEntry {
                binding: 2,
                resource: BindingResource::Sampler(&sampler),
            },
        ],
    });

    let vertex_capacity = 65536usize;
    let vertex_buffer = device.create_buffer(&BufferDescriptor {
        label: Some("droidspaces-terminal-vertices"),
        size: (vertex_capacity * std::mem::size_of::<InstanceData>()) as u64,
        usage: BufferUsages::VERTEX | BufferUsages::COPY_DST,
        mapped_at_creation: false,
    });

    Gpu {
        instance,
        adapter,
        device,
        queue,
        lost,
        atlas_texture,
        pipeline_layout,
        pipelines: HashMap::new(),
        bind_group,
        uniform_buffer,
        vertex_buffer,
        vertex_capacity,
        uploaded_seq: 0,
        surfaces: HashMap::new(),
    }
}

fn ensure_gpu(guard: &mut Option<Gpu>) -> Result<&mut Gpu, String> {
    let needs_new = match guard.as_ref() {
        Some(gpu) => gpu.lost.load(Ordering::Acquire),
        None => true,
    };
    if needs_new {
        // Drop the old device and every surface bound to its instance before
        // creating the replacement.
        *guard = None;
        *guard = Some(init_gpu()?);
    }
    Ok(guard.as_mut().expect("GPU slot initialized above"))
}

#[cfg(target_os = "android")]
fn select_surface_format(caps: &wgpu::SurfaceCapabilities) -> Option<TextureFormat> {
    let rgba_family = |candidate: &TextureFormat| {
        matches!(
            candidate,
            TextureFormat::Rgba8Unorm
                | TextureFormat::Bgra8Unorm
                | TextureFormat::Rgba8UnormSrgb
                | TextureFormat::Bgra8UnormSrgb
        )
    };
    let carries_color = |candidate: &TextureFormat| candidate.components() >= 3;
    if let Some(format) = caps
        .formats
        .iter()
        .copied()
        .find(|f| *f == TextureFormat::Rgba8Unorm)
    {
        return Some(format);
    }
    if let Some(format) = caps
        .formats
        .iter()
        .copied()
        .find(|f| rgba_family(f) && !f.has_srgb_suffix())
    {
        crate::log::warn(&format!("surface format fallback: {format:?}"));
        return Some(format);
    }
    if let Some(format) = caps.formats.iter().copied().find(|f| rgba_family(f)) {
        crate::log::warn(&format!("surface format fallback (srgb): {format:?}"));
        return Some(format);
    }
    if let Some(format) = caps
        .formats
        .iter()
        .copied()
        .find(|f| !f.has_srgb_suffix() && carries_color(f))
    {
        crate::log::warn(&format!("surface format fallback (non-rgba): {format:?}"));
        return Some(format);
    }
    caps.formats
        .iter()
        .copied()
        .find(|f| carries_color(f))
        .inspect(|format| {
            crate::log::warn(&format!("surface format fallback (unusual): {format:?}"));
        })
}

#[cfg(target_os = "android")]
fn select_present_mode(caps: &wgpu::SurfaceCapabilities) -> PresentMode {
    if caps.present_modes.contains(&PresentMode::Mailbox) {
        PresentMode::Mailbox
    } else if caps.present_modes.contains(&PresentMode::Fifo) {
        PresentMode::Fifo
    } else if caps.present_modes.contains(&PresentMode::AutoVsync) {
        PresentMode::AutoVsync
    } else {
        caps.present_modes
            .first()
            .copied()
            .unwrap_or(PresentMode::Fifo)
    }
}

fn configure_checked(
    device: &Device,
    surface: &Surface<'static>,
    config: &SurfaceConfiguration,
) -> bool {
    let scope = device.push_error_scope(wgpu::ErrorFilter::Validation);
    surface.configure(device, config);
    match block_on(scope.pop()) {
        None => true,
        Some(error) => {
            crate::log::error(&format!(
                "surface configure failed {}x{} {:?}: {error:?}",
                config.width, config.height, config.format
            ));
            false
        }
    }
}

#[cfg(target_os = "android")]
pub fn attach_surface(
    session_id: u64,
    env: *mut c_void,
    surface_obj: *mut c_void,
    width: u32,
    height: u32,
) -> bool {
    if surface_obj.is_null() || width == 0 || height == 0 {
        return false;
    }
    let window = unsafe { android::from_surface(env, surface_obj) };
    if window.is_null() {
        crate::log::error("attach_surface: ANativeWindow_fromSurface returned null");
        return false;
    }
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        attach_surface_inner(session_id, window, width, height)
    }));
    let ok = match result {
        Ok(ok) => ok,
        Err(payload) => {
            crate::log::error(&format!(
                "attach_surface panicked: {}",
                panic_text(payload.as_ref())
            ));
            false
        }
    };
    // The Vulkan surface created from this window keeps its own reference;
    // release the caller-owned reference from ANativeWindow_fromSurface.
    android::release(window);
    ok
}

#[cfg(not(target_os = "android"))]
pub fn attach_surface(
    session_id: u64,
    env: *mut c_void,
    surface_obj: *mut c_void,
    width: u32,
    height: u32,
) -> bool {
    let _ = (session_id, env, surface_obj, width, height);
    false
}

#[cfg(target_os = "android")]
fn attach_surface_inner(session_id: u64, window: *mut c_void, width: u32, height: u32) -> bool {
    unsafe {
        android::set_buffers_geometry(window, width as i32, height as i32);
    }

    let mut guard = GPU.lock();
    let gpu = match ensure_gpu(&mut guard) {
        Ok(gpu) => gpu,
        Err(e) => {
            crate::log::error(&format!("attach_surface: {e}"));
            return false;
        }
    };

    // Two live Vulkan surfaces on one ANativeWindow make swapchain creation fail.
    if let Some(old) = gpu.surfaces.remove(&session_id) {
        drop(old);
    }

    let Some(surface) = create_wgpu_surface(&gpu.instance, window) else {
        return false;
    };
    let caps = surface.get_capabilities(&gpu.adapter);
    if caps.formats.is_empty() {
        crate::log::error("surface reports no formats");
        return false;
    }
    let Some(format) = select_surface_format(&caps) else {
        crate::log::error("surface reports no color format");
        return false;
    };
    let present_mode = select_present_mode(&caps);
    let alpha_mode = if caps.alpha_modes.contains(&CompositeAlphaMode::Opaque) {
        CompositeAlphaMode::Opaque
    } else {
        CompositeAlphaMode::Auto
    };

    let config = SurfaceConfiguration {
        usage: TextureUsages::RENDER_ATTACHMENT,
        format,
        color_space: wgpu::SurfaceColorSpace::Srgb,
        width,
        height,
        present_mode,
        desired_maximum_frame_latency: 2,
        alpha_mode,
        view_formats: vec![],
    };
    if !configure_checked(&gpu.device, &surface, &config) {
        return false;
    }

    if !gpu.pipelines.contains_key(&format) {
        let pipeline = create_pipeline(&gpu.device, &gpu.pipeline_layout, format);
        gpu.pipelines.insert(format, pipeline);
    }
    crate::log::info(&format!(
        "surface configured {width}x{height} format={format:?} present={present_mode:?} alpha={alpha_mode:?}"
    ));
    gpu.surfaces.insert(
        session_id,
        SurfaceState {
            surface,
            config,
            width,
            height,
            last_gen: 0,
            last_blink: false,
            last_font_bits: 0,
            needs_full: true,
            invalid: false,
            logged_first: false,
        },
    );
    true
}

pub fn resize_surface(session_id: u64, width: u32, height: u32) -> bool {
    if width == 0 || height == 0 {
        return false;
    }
    let mut guard = GPU.lock();
    let Some(gpu) = guard.as_mut() else {
        return false;
    };
    let Some(state) = gpu.surfaces.get_mut(&session_id) else {
        return false;
    };
    if state.invalid {
        return false;
    }
    if state.width == width && state.height == height {
        return true;
    }
    let old_width = state.width;
    let old_height = state.height;
    state.width = width;
    state.height = height;
    state.config.width = width;
    state.config.height = height;
    if !configure_checked(&gpu.device, &state.surface, &state.config) {
        state.invalid = true;
        return false;
    }
    state.last_gen = 0;
    state.last_blink = false;
    crate::log::info(&format!(
        "surface resized {old_width}x{old_height} -> {width}x{height}"
    ));
    true
}

#[cfg(target_os = "android")]
fn create_wgpu_surface(instance: &Instance, window: *mut c_void) -> Option<Surface<'static>> {
    let non_null = NonNull::new(window)?;
    let window_handle = AndroidNdkWindowHandle::new(non_null);
    let result = unsafe {
        instance.create_surface_unsafe(SurfaceTargetUnsafe::RawHandle {
            raw_display_handle: Some(AndroidDisplayHandle::new().into()),
            raw_window_handle: window_handle.into(),
        })
    };
    match result {
        Ok(surface) => Some(surface),
        Err(e) => {
            crate::log::error(&format!("create_surface failed: {e}"));
            None
        }
    }
}

pub fn detach_surface(session_id: u64) {
    let mut guard = GPU.lock();
    if let Some(gpu) = guard.as_mut() {
        if let Some(state) = gpu.surfaces.remove(&session_id) {
            drop(state.surface);
        }
    }
}

pub fn surface_invalidated(session_id: u64) -> bool {
    let mut guard = GPU.lock();
    let Some(gpu) = guard.as_mut() else {
        return false;
    };
    if gpu.lost.load(Ordering::Acquire) {
        return true;
    }
    gpu.surfaces
        .get(&session_id)
        .map(|state| state.invalid)
        .unwrap_or(false)
}

pub fn render_frame(
    session: &Arc<Session>,
    session_id: u64,
    width: u32,
    height: u32,
    blink_on: bool,
    force: bool,
) -> bool {
    let frame_arc = {
        let guard = session.shared.frame.lock();
        guard.clone()
    };
    let Some(frame) = frame_arc else {
        return false;
    };
    let frame_gen = session.shared.frame_gen.load(Ordering::SeqCst);

    let mut guard = GPU.lock();
    let Some(gpu) = guard.as_mut() else {
        return false;
    };
    if gpu.lost.load(Ordering::Acquire) {
        return false;
    }

    let Some(mut state) = gpu.surfaces.remove(&session_id) else {
        return false;
    };
    if state.invalid {
        gpu.surfaces.insert(session_id, state);
        return false;
    }

    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        render_with_state(
            gpu, &mut state, session, frame, frame_gen, width, height, blink_on, force,
        )
    }));
    let ok = match result {
        Ok(ok) => ok,
        Err(payload) => {
            crate::log::error(&format!(
                "render_frame panicked: {}",
                panic_text(payload.as_ref())
            ));
            state.invalid = true;
            false
        }
    };
    gpu.surfaces.insert(session_id, state);
    ok
}

fn panic_text(payload: &(dyn std::any::Any + Send)) -> String {
    if let Some(text) = payload.downcast_ref::<&'static str>() {
        (*text).to_string()
    } else if let Some(text) = payload.downcast_ref::<String>() {
        text.clone()
    } else {
        "unknown panic payload".to_string()
    }
}

fn render_with_state(
    gpu: &mut Gpu,
    state: &mut SurfaceState,
    session: &Arc<Session>,
    frame: Arc<Frame>,
    frame_gen: u64,
    width: u32,
    height: u32,
    blink_on: bool,
    force: bool,
) -> bool {
    if state.width != width || state.height != height {
        state.width = width;
        state.height = height;
        state.config.width = width;
        state.config.height = height;
        if !configure_checked(&gpu.device, &state.surface, &state.config) {
            state.invalid = true;
            return false;
        }
        state.last_gen = 0;
        state.last_blink = false;
    }

    if !force
        && state.last_gen == frame_gen
        && state.last_blink == blink_on
        && state.last_font_bits == session.shared.font_size_bits.load(Ordering::Relaxed)
    {
        return false;
    }

    let cell_w = session.shared.cell_w.load(Ordering::Relaxed).max(1);
    let cell_h = session.shared.cell_h.load(Ordering::Relaxed).max(1);
    let font_size = f32::from_bits(session.shared.font_size_bits.load(Ordering::Relaxed)).max(1.0);

    let mut instances: Vec<InstanceData> = Vec::with_capacity(frame.cells.len() * 2);
    let mut glyph_instances = 0usize;

    // Build instances while holding the font engine lock so the atlas stays consistent.
    {
        let mut font_guard = crate::font::lock();
        let fonts = font_guard.get_or_insert_with(crate::font::FontEngine::empty);
        let metrics = fonts.metrics(font_size);
        let atlas_size = crate::font::ATLAS_SIZE as f32;

        let cell_w_f = cell_w as f32;
        let cell_h_f = cell_h as f32;
        let cols = frame.cols as u32;
        let rows = frame.rows as u32;

        let cursor = frame.cursor;
        let cursor_visible = cursor
            .map(|c| c.visible && (!c.blinking || blink_on))
            .unwrap_or(false);
        let cursor_color = cursor.map(|c| c.color).unwrap_or(frame.default_fg);

        for y in 0..rows {
            for x in 0..cols {
                let Some(cell) = frame.cell(x as u16, y as u16) else {
                    continue;
                };
                if cell.width == 0 {
                    continue;
                }
                let px = x as f32 * cell_w_f;
                let py = y as f32 * cell_h_f;
                let pw = cell.width as f32 * cell_w_f;
                let ph = cell_h_f;

                let is_cursor_cell = cursor_visible
                    && cursor
                        .map(|c| c.x as u32 == x && c.y as u32 == y)
                        .unwrap_or(false);
                let cursor_block = is_cursor_cell && cursor.map(|c| c.style == 0).unwrap_or(false);

                let mut fg = cell.fg;
                let mut bg = cell.bg;
                if cursor_block {
                    bg = cursor_color;
                    fg = frame.default_bg;
                }

                if bg != frame.default_bg {
                    instances.push(InstanceData {
                        rect: [px, py, pw, ph],
                        uv: [0.0; 4],
                        color: rgba(bg, 1.0),
                        params: [0.0; 4],
                    });
                }

                // Decorations drawn before text.
                let underline = underline_kind(cell.flags);
                if underline > 0 && !cursor_block {
                    let thick = (cell_h_f / 16.0).max(1.0);
                    let uy = py + ph - thick;
                    let deco = rgba(cell.deco, 1.0);
                    match underline {
                        2 => {
                            instances.push(InstanceData {
                                rect: [px, py + ph - thick * 3.0, pw, thick],
                                uv: [0.0; 4],
                                color: deco,
                                params: [0.0; 4],
                            });
                            instances.push(InstanceData {
                                rect: [px, uy, pw, thick],
                                uv: [0.0; 4],
                                color: deco,
                                params: [0.0; 4],
                            });
                        }
                        4 => {
                            let seg = (cell_w_f / 3.0).max(2.0);
                            let mut sx = px;
                            while sx < px + pw {
                                instances.push(InstanceData {
                                    rect: [sx, uy, seg * 0.5, thick],
                                    uv: [0.0; 4],
                                    color: deco,
                                    params: [0.0; 4],
                                });
                                sx += seg;
                            }
                        }
                        5 => {
                            let seg = (cell_w_f / 2.0).max(2.0);
                            let mut sx = px;
                            while sx < px + pw {
                                instances.push(InstanceData {
                                    rect: [sx, uy, seg * 0.6, thick],
                                    uv: [0.0; 4],
                                    color: deco,
                                    params: [0.0; 4],
                                });
                                sx += seg;
                            }
                        }
                        _ => {
                            instances.push(InstanceData {
                                rect: [px, uy, pw, thick],
                                uv: [0.0; 4],
                                color: deco,
                                params: [0.0; 4],
                            });
                        }
                    }
                }
                if cell.flags & FLAG_STRIKE != 0 && !cursor_block {
                    let thick = (cell_h_f / 18.0).max(1.0);
                    instances.push(InstanceData {
                        rect: [px, py + ph * 0.5 - thick * 0.5, pw, thick],
                        uv: [0.0; 4],
                        color: rgba(cell.fg, 1.0),
                        params: [0.0; 4],
                    });
                }
                if cell.flags & FLAG_OVERLINE != 0 && !cursor_block {
                    let thick = (cell_h_f / 18.0).max(1.0);
                    instances.push(InstanceData {
                        rect: [px, py, pw, thick],
                        uv: [0.0; 4],
                        color: rgba(cell.fg, 1.0),
                        params: [0.0; 4],
                    });
                }

                let cluster = frame.cluster(cell);
                if !cluster.is_empty() && cluster != " " {
                    let bold = cell.flags & FLAG_BOLD != 0;
                    let italic = cell.flags & FLAG_ITALIC != 0;
                    let shaped = fonts.shape(cluster, bold, italic, font_size);
                    let baseline = py + metrics.ascent.round();
                    for glyph in &shaped {
                        if let Some(atlas_glyph) = fonts.ensure_glyph(glyph) {
                            if atlas_glyph.w == 0 || atlas_glyph.h == 0 {
                                continue;
                            }
                            let gx = px + glyph.x.round() + atlas_glyph.left as f32;
                            let gy = baseline
                                - glyph.font_size * glyph.y_offset
                                - atlas_glyph.top as f32;
                            let u0 = atlas_glyph.x as f32 / atlas_size;
                            let v0 = atlas_glyph.y as f32 / atlas_size;
                            let u1 = (atlas_glyph.x + atlas_glyph.w as i32) as f32 / atlas_size;
                            let v1 = (atlas_glyph.y + atlas_glyph.h as i32) as f32 / atlas_size;
                            let mode = if atlas_glyph.is_color { 2.0 } else { 1.0 };
                            instances.push(InstanceData {
                                rect: [gx, gy, atlas_glyph.w as f32, atlas_glyph.h as f32],
                                uv: [u0, v0, u1, v1],
                                color: rgba(fg, 1.0),
                                params: [mode, 0.0, 0.0, 0.0],
                            });
                            glyph_instances += 1;
                        }
                    }
                }

                if is_cursor_cell && !cursor_block {
                    let style = cursor.map(|c| c.style).unwrap_or(0);
                    let color = rgba(cursor_color, 1.0);
                    match style {
                        1 => {
                            let bw = (cell_w_f / 8.0).max(2.0).min(cell_w_f);
                            instances.push(InstanceData {
                                rect: [px, py, bw, ph],
                                uv: [0.0; 4],
                                color,
                                params: [0.0; 4],
                            });
                        }
                        2 => {
                            let bh = (cell_h_f / 8.0).max(2.0).min(cell_h_f);
                            instances.push(InstanceData {
                                rect: [px, py + ph - bh, pw, bh],
                                uv: [0.0; 4],
                                color,
                                params: [0.0; 4],
                            });
                        }
                        3 => {
                            let t = (cell_h_f / 16.0).max(1.0);
                            instances.push(InstanceData {
                                rect: [px, py, pw, t],
                                uv: [0.0; 4],
                                color,
                                params: [0.0; 4],
                            });
                            instances.push(InstanceData {
                                rect: [px, py + ph - t, pw, t],
                                uv: [0.0; 4],
                                color,
                                params: [0.0; 4],
                            });
                            instances.push(InstanceData {
                                rect: [px, py, t, ph],
                                uv: [0.0; 4],
                                color,
                                params: [0.0; 4],
                            });
                            instances.push(InstanceData {
                                rect: [px + pw - t, py, t, ph],
                                uv: [0.0; 4],
                                color,
                                params: [0.0; 4],
                            });
                        }
                        _ => {}
                    }
                }
            }
        }

        // Upload atlas changes.
        let (full, rects, new_seq) = fonts.dirty_since(gpu.uploaded_seq);
        if full || state.needs_full {
            gpu.queue.write_texture(
                TexelCopyTextureInfo {
                    texture: &gpu.atlas_texture,
                    mip_level: 0,
                    origin: wgpu::Origin3d::ZERO,
                    aspect: TextureAspect::All,
                },
                fonts.atlas_data(),
                TexelCopyBufferLayout {
                    offset: 0,
                    bytes_per_row: Some(crate::font::ATLAS_SIZE * 4),
                    rows_per_image: Some(crate::font::ATLAS_SIZE),
                },
                Extent3d {
                    width: crate::font::ATLAS_SIZE,
                    height: crate::font::ATLAS_SIZE,
                    depth_or_array_layers: 1,
                },
            );
            state.needs_full = false;
        } else if !rects.is_empty() {
            let atlas_size = crate::font::ATLAS_SIZE as usize;
            let data = fonts.atlas_data();
            for r in &rects {
                if r.w == 0 || r.h == 0 {
                    continue;
                }
                let mut tmp = Vec::with_capacity((r.w * r.h * 4) as usize);
                for row in 0..r.h as usize {
                    let src_y = r.y as usize + row;
                    let src_x = r.x as usize;
                    if src_y >= atlas_size || src_x + r.w as usize > atlas_size {
                        continue;
                    }
                    let start = (src_y * atlas_size + src_x) * 4;
                    let end = start + r.w as usize * 4;
                    tmp.extend_from_slice(&data[start..end]);
                }
                if tmp.len() != (r.w * r.h * 4) as usize {
                    continue;
                }
                gpu.queue.write_texture(
                    TexelCopyTextureInfo {
                        texture: &gpu.atlas_texture,
                        mip_level: 0,
                        origin: wgpu::Origin3d {
                            x: r.x as u32,
                            y: r.y as u32,
                            z: 0,
                        },
                        aspect: TextureAspect::All,
                    },
                    &tmp,
                    TexelCopyBufferLayout {
                        offset: 0,
                        bytes_per_row: Some(r.w * 4),
                        rows_per_image: Some(r.h),
                    },
                    Extent3d {
                        width: r.w,
                        height: r.h,
                        depth_or_array_layers: 1,
                    },
                );
            }
        }
        gpu.uploaded_seq = new_seq;
    }

    // Grow vertex buffer if needed.
    if instances.len() > gpu.vertex_capacity {
        let new_capacity = (instances.len() + instances.len() / 2).next_power_of_two();
        gpu.vertex_buffer = gpu.device.create_buffer(&BufferDescriptor {
            label: Some("droidspaces-terminal-vertices"),
            size: (new_capacity * std::mem::size_of::<InstanceData>()) as u64,
            usage: BufferUsages::VERTEX | BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        gpu.vertex_capacity = new_capacity;
    }

    let uniforms = Uniforms {
        screen: [width as f32, height as f32, 0.0, 0.0],
    };
    gpu.queue
        .write_buffer(&gpu.uniform_buffer, 0, bytemuck::bytes_of(&uniforms));
    if !instances.is_empty() {
        gpu.queue
            .write_buffer(&gpu.vertex_buffer, 0, bytemuck::cast_slice(&instances));
    }

    let bg = rgba(frame.default_bg, 1.0);

    let surface_tex = match state.surface.get_current_texture() {
        wgpu::CurrentSurfaceTexture::Success(t) => t,
        wgpu::CurrentSurfaceTexture::Suboptimal(t) => {
            let result = draw_and_present(gpu, state, t, &instances, bg);
            if !configure_checked(&gpu.device, &state.surface, &state.config) {
                state.invalid = true;
            }
            if result {
                state.last_gen = frame_gen;
            }
            state.last_blink = blink_on;
            state.last_font_bits = session.shared.font_size_bits.load(Ordering::Relaxed);
            return result;
        }
        wgpu::CurrentSurfaceTexture::Timeout | wgpu::CurrentSurfaceTexture::Occluded => {
            return false;
        }
        wgpu::CurrentSurfaceTexture::Outdated => {
            if !configure_checked(&gpu.device, &state.surface, &state.config) {
                state.invalid = true;
            }
            state.last_gen = 0;
            return false;
        }
        wgpu::CurrentSurfaceTexture::Lost => {
            crate::log::warn("surface lost during acquire");
            state.invalid = true;
            return false;
        }
        wgpu::CurrentSurfaceTexture::Validation => {
            crate::log::warn("surface acquire validation error");
            return false;
        }
    };

    let result = draw_and_present(gpu, state, surface_tex, &instances, bg);
    if result {
        state.last_gen = frame_gen;
        state.last_blink = blink_on;
        state.last_font_bits = session.shared.font_size_bits.load(Ordering::Relaxed);
        if !state.logged_first {
            state.logged_first = true;
            crate::log::info(&format!(
                "frame drawn {}x{} cells={} instances={} glyphs={} bg={:?}",
                width,
                height,
                frame.cols as u32 * frame.rows as u32,
                instances.len(),
                glyph_instances,
                frame.default_bg
            ));
        }
    }
    result
}

fn draw_to_view(
    gpu: &Gpu,
    format: TextureFormat,
    view: &wgpu::TextureView,
    instances: &[InstanceData],
    bg: [f32; 4],
) -> bool {
    let Some(pipeline) = gpu.pipelines.get(&format) else {
        return false;
    };
    let mut encoder = gpu
        .device
        .create_command_encoder(&CommandEncoderDescriptor {
            label: Some("droidspaces-terminal-encoder"),
        });
    {
        let mut pass = encoder.begin_render_pass(&RenderPassDescriptor {
            label: Some("droidspaces-terminal-pass"),
            color_attachments: &[Some(RenderPassColorAttachment {
                view,
                depth_slice: None,
                resolve_target: None,
                ops: Operations {
                    load: LoadOp::Clear(Color {
                        r: bg[0] as f64,
                        g: bg[1] as f64,
                        b: bg[2] as f64,
                        a: 1.0,
                    }),
                    store: StoreOp::Store,
                },
            })],
            depth_stencil_attachment: None,
            timestamp_writes: None,
            occlusion_query_set: None,
            multiview_mask: None,
        });
        pass.set_pipeline(pipeline);
        pass.set_bind_group(0, &gpu.bind_group, &[]);
        if !instances.is_empty() {
            pass.set_vertex_buffer(0, gpu.vertex_buffer.slice(..));
            pass.draw(0..6, 0..instances.len() as u32);
        }
    }
    gpu.queue.submit(Some(encoder.finish()));
    true
}

fn draw_and_present(
    gpu: &Gpu,
    state: &SurfaceState,
    surface_tex: SurfaceTexture,
    instances: &[InstanceData],
    bg: [f32; 4],
) -> bool {
    let view = surface_tex
        .texture
        .create_view(&TextureViewDescriptor::default());
    let ok = draw_to_view(gpu, state.config.format, &view, instances, bg);
    if ok {
        gpu.queue.present(surface_tex);
    }
    ok
}

#[cfg(target_os = "android")]
mod android {
    use std::ffi::c_void;

    #[link(name = "android")]
    unsafe extern "C" {
        pub fn ANativeWindow_fromSurface(env: *mut c_void, surface: *mut c_void) -> *mut c_void;
        pub fn ANativeWindow_release(window: *mut c_void);
        pub fn ANativeWindow_setBuffersGeometry(
            window: *mut c_void,
            width: i32,
            height: i32,
            format: i32,
        ) -> i32;
    }

    pub unsafe fn from_surface(env: *mut c_void, surface_obj: *mut c_void) -> *mut c_void {
        if env.is_null() {
            return std::ptr::null_mut();
        }
        unsafe { ANativeWindow_fromSurface(env, surface_obj) }
    }

    pub unsafe fn set_buffers_geometry(window: *mut c_void, width: i32, height: i32) {
        let ret = unsafe { ANativeWindow_setBuffersGeometry(window, width, height, 1) };
        if ret != 0 {
            crate::log::error(&format!("ANativeWindow_setBuffersGeometry failed: {ret}"));
        }
    }

    pub fn release(window: *mut c_void) {
        unsafe {
            ANativeWindow_release(window);
        }
    }
}

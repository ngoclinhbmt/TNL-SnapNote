//! Vẽ lớp đánh dấu bằng tiny-skia, chữ bằng ab_glyph (font Arial của Windows).

use crate::model::Annotation;
use ab_glyph::{Font, FontVec, PxScale, ScaleFont};
use image::RgbaImage;
use std::path::Path;
use std::sync::OnceLock;
use tiny_skia::{FillRule, Paint, PathBuilder, Pixmap, Rect, Stroke, Transform};

static FONT_BOLD: OnceLock<Option<FontVec>> = OnceLock::new();
static FONT_REG: OnceLock<Option<FontVec>> = OnceLock::new();

fn font_dir() -> std::path::PathBuf {
    std::path::PathBuf::from(std::env::var("WINDIR").unwrap_or_else(|_| "C:\\Windows".into())).join("Fonts")
}

fn load_font(names: &[&str]) -> Option<FontVec> {
    for n in names {
        let p = if n.starts_with('/') { std::path::PathBuf::from(n) } else { font_dir().join(n) };
        if let Ok(b) = std::fs::read(&p) {
            if let Ok(f) = FontVec::try_from_vec(b) {
                return Some(f);
            }
        }
    }
    None
}

pub fn font_bold() -> Option<&'static FontVec> {
    FONT_BOLD
        .get_or_init(|| load_font(&["arialbd.ttf", "arial.ttf", "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"]))
        .as_ref()
}

pub fn font_regular() -> Option<&'static FontVec> {
    FONT_REG
        .get_or_init(|| load_font(&["arial.ttf", "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"]))
        .as_ref()
}

pub fn argb_to_color(c: u32) -> tiny_skia::Color {
    tiny_skia::Color::from_rgba8(((c >> 16) & 0xff) as u8, ((c >> 8) & 0xff) as u8, (c & 0xff) as u8, ((c >> 24) & 0xff) as u8)
}

fn paint(c: u32) -> Paint<'static> {
    let mut p = Paint::default();
    p.set_color(argb_to_color(c));
    p.anti_alias = true;
    p
}

pub fn text_width(font: &FontVec, size: f32, s: &str) -> f32 {
    let sf = font.as_scaled(PxScale::from(size));
    s.chars().map(|c| sf.h_advance(font.glyph_id(c))).sum()
}

/// Vẽ chữ; `top` là mép trên dòng chữ. Trả về độ rộng.
pub fn draw_text(pm: &mut Pixmap, font: &FontVec, size: f32, color: u32, x: f32, top: f32, s: &str) -> f32 {
    let scale = PxScale::from(size);
    let sf = font.as_scaled(scale);
    let base = top + sf.ascent();
    let (r, g, b, a) = (((color >> 16) & 0xff) as f32, ((color >> 8) & 0xff) as f32, (color & 0xff) as f32, ((color >> 24) & 0xff) as f32 / 255.0);
    let w = pm.width() as i32;
    let h = pm.height() as i32;
    let mut pen = x;
    let data = pm.data_mut();
    for ch in s.chars() {
        let gid = font.glyph_id(ch);
        let glyph = gid.with_scale_and_position(scale, ab_glyph::point(pen, base));
        if let Some(og) = font.outline_glyph(glyph) {
            let bb = og.px_bounds();
            og.draw(|gx, gy, cov| {
                let px = bb.min.x as i32 + gx as i32;
                let py = bb.min.y as i32 + gy as i32;
                if px < 0 || py < 0 || px >= w || py >= h {
                    return;
                }
                let al = (cov * a).clamp(0.0, 1.0);
                if al <= 0.0 {
                    return;
                }
                let i = ((py * w + px) * 4) as usize;
                // dữ liệu premultiplied
                data[i] = (r * al + data[i] as f32 * (1.0 - al)) as u8;
                data[i + 1] = (g * al + data[i + 1] as f32 * (1.0 - al)) as u8;
                data[i + 2] = (b * al + data[i + 2] as f32 * (1.0 - al)) as u8;
                data[i + 3] = (255.0 * al + data[i + 3] as f32 * (1.0 - al)) as u8;
            });
        }
        pen += sf.h_advance(gid);
    }
    pen - x
}

#[derive(Clone, Copy, Debug)]
pub struct Dst {
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
}

impl Dst {
    pub fn sx(&self, v: f32) -> f32 {
        self.x + v * self.w
    }
    pub fn sy(&self, v: f32) -> f32 {
        self.y + v * self.h
    }
    pub fn base(&self) -> f32 {
        self.w.min(self.h)
    }
}

fn stroke(w: f32) -> Stroke {
    Stroke { width: w.max(1.0), line_cap: tiny_skia::LineCap::Round, line_join: tiny_skia::LineJoin::Round, ..Default::default() }
}

/// Khung bao (toạ độ pixmap) của một nét.
pub fn bounds(a: &Annotation, d: &Dst) -> (f32, f32, f32, f32) {
    let p = &a.pts;
    if p.len() < 2 {
        return (0.0, 0.0, 0.0, 0.0);
    }
    match a.kind.as_str() {
        "NUMBER" => {
            let r = (a.text_size * d.base()).max(6.0);
            (d.sx(p[0]) - r, d.sy(p[1]) - r, d.sx(p[0]) + r, d.sy(p[1]) + r)
        }
        "TEXT" => {
            let size = (a.text_size * d.base()).max(8.0);
            let lines: Vec<&str> = a.text.split('\n').collect();
            let w = font_bold().map(|f| lines.iter().map(|l| text_width(f, size, l)).fold(0.0, f32::max)).unwrap_or(size * 5.0);
            let pad = size * 0.3;
            let lh = size * 1.2;
            (d.sx(p[0]), d.sy(p[1]), d.sx(p[0]) + w + pad * 2.0, d.sy(p[1]) + lh * lines.len() as f32 + pad * 2.0)
        }
        _ => {
            let (mut l, mut t, mut r, mut b) = (f32::MAX, f32::MAX, f32::MIN, f32::MIN);
            let mut i = 0;
            while i + 1 < p.len() {
                l = l.min(d.sx(p[i]));
                r = r.max(d.sx(p[i]));
                t = t.min(d.sy(p[i + 1]));
                b = b.max(d.sy(p[i + 1]));
                i += 2;
            }
            (l, t, r, b)
        }
    }
}

pub fn draw_all(pm: &mut Pixmap, anns: &[Annotation], d: &Dst) {
    for a in anns {
        draw_one(pm, a, d);
    }
}

pub fn draw_one(pm: &mut Pixmap, a: &Annotation, d: &Dst) {
    let base = d.base();
    let sw = (a.stroke_w * base).max(1.0);
    let p = &a.pts;
    let pt = paint(a.argb());
    match a.kind.as_str() {
        "RECT" | "OVAL" => {
            if p.len() < 4 {
                return;
            }
            let l = d.sx(p[0]).min(d.sx(p[2]));
            let t = d.sy(p[1]).min(d.sy(p[3]));
            let r = d.sx(p[0]).max(d.sx(p[2]));
            let b = d.sy(p[1]).max(d.sy(p[3]));
            let Some(rect) = Rect::from_ltrb(l, t, r.max(l + 1.0), b.max(t + 1.0)) else { return };
            let path = if a.kind == "RECT" { Some(PathBuilder::from_rect(rect)) } else { PathBuilder::from_oval(rect) };
            if let Some(path) = path {
                pm.stroke_path(&path, &pt, &stroke(sw), Transform::identity(), None);
            }
        }
        "ARROW" => {
            if p.len() < 4 {
                return;
            }
            let (x1, y1, x2, y2) = (d.sx(p[0]), d.sy(p[1]), d.sx(p[2]), d.sy(p[3]));
            let ang = (y2 - y1).atan2(x2 - x1);
            let head = (sw * 4.0).max(base * 0.035);
            let a1 = ang + std::f32::consts::PI * 0.82;
            let a2 = ang - std::f32::consts::PI * 0.82;
            let mut pb = PathBuilder::new();
            pb.move_to(x1, y1);
            pb.line_to(x2, y2);
            pb.move_to(x2, y2);
            pb.line_to(x2 + head * a1.cos(), y2 + head * a1.sin());
            pb.move_to(x2, y2);
            pb.line_to(x2 + head * a2.cos(), y2 + head * a2.sin());
            if let Some(path) = pb.finish() {
                pm.stroke_path(&path, &pt, &stroke(sw), Transform::identity(), None);
            }
        }
        "PEN" => {
            if p.len() < 4 {
                return;
            }
            let mut pb = PathBuilder::new();
            pb.move_to(d.sx(p[0]), d.sy(p[1]));
            let mut i = 2;
            while i + 1 < p.len() {
                pb.line_to(d.sx(p[i]), d.sy(p[i + 1]));
                i += 2;
            }
            if let Some(path) = pb.finish() {
                pm.stroke_path(&path, &pt, &stroke(sw), Transform::identity(), None);
            }
        }
        "NUMBER" => {
            if p.len() < 2 {
                return;
            }
            let r = (a.text_size * base).max(6.0);
            let (cx, cy) = (d.sx(p[0]), d.sy(p[1]));
            if let Some(c) = PathBuilder::from_circle(cx, cy, r) {
                pm.fill_path(&c, &pt, FillRule::Winding, Transform::identity(), None);
            }
            if let Some(c) = PathBuilder::from_circle(cx, cy, r - r * 0.06) {
                pm.stroke_path(&c, &paint(0xFFFFFFFF), &stroke(r * 0.12), Transform::identity(), None);
            }
            let c = a.argb();
            let lum = ((c >> 16) & 0xff) as f32 * 0.299 + ((c >> 8) & 0xff) as f32 * 0.587 + (c & 0xff) as f32 * 0.114;
            let tc = if lum > 186.0 { 0xFF000000 } else { 0xFFFFFFFF };
            if let Some(f) = font_bold() {
                let size = r * if a.text.chars().count() > 1 { 1.1 } else { 1.35 };
                let w = text_width(f, size, &a.text);
                let sf = f.as_scaled(PxScale::from(size));
                let top = cy - (sf.ascent() + sf.descent()) / 2.0;
                draw_text(pm, f, size, tc, cx - w / 2.0, top, &a.text);
            }
        }
        "TEXT" => {
            if p.len() < 2 || a.text.trim().is_empty() {
                return;
            }
            let Some(f) = font_bold() else { return };
            let size = (a.text_size * base).max(8.0);
            let lines: Vec<&str> = a.text.split('\n').collect();
            let lh = size * 1.2;
            let w = lines.iter().map(|l| text_width(f, size, l)).fold(0.0, f32::max);
            let pad = size * 0.3;
            let (left, top) = (d.sx(p[0]), d.sy(p[1]));
            if let Some(rect) = Rect::from_xywh(left, top, w + pad * 2.0, lh * lines.len() as f32 + pad * 2.0) {
                let path = PathBuilder::from_rect(rect);
                pm.fill_path(&path, &paint(0xEBFFFFFF), FillRule::Winding, Transform::identity(), None);
                pm.stroke_path(&path, &pt, &stroke((size * 0.08).max(1.0)), Transform::identity(), None);
            }
            let mut y = top + pad;
            for l in lines {
                draw_text(pm, f, size, a.argb(), left + pad, y, l);
                y += lh;
            }
        }
        _ => {}
    }
}

pub fn rgba_to_pixmap(img: &RgbaImage) -> Option<Pixmap> {
    let size = tiny_skia::IntSize::from_wh(img.width(), img.height())?;
    // ảnh chụp màn hình không trong suốt nên RGBA = premultiplied
    Pixmap::from_vec(img.as_raw().clone(), size)
}

pub fn pixmap_to_rgba(pm: &Pixmap) -> RgbaImage {
    RgbaImage::from_raw(pm.width(), pm.height(), pm.data().to_vec()).unwrap_or_else(|| RgbaImage::new(1, 1))
}

pub fn load_rgba(path: &Path) -> Option<RgbaImage> {
    let img = image::open(path).ok()?;
    Some(img.to_rgba8())
}

pub fn scaled(img: &RgbaImage, max_dim: u32) -> RgbaImage {
    let long = img.width().max(img.height());
    if long <= max_dim {
        return img.clone();
    }
    let s = max_dim as f32 / long as f32;
    let w = ((img.width() as f32 * s) as u32).max(1);
    let h = ((img.height() as f32 * s) as u32).max(1);
    image::imageops::resize(img, w, h, image::imageops::FilterType::Triangle)
}

/// Ảnh + đánh dấu, cạnh dài ≤ max_dim.
pub fn render_file(path: &Path, anns: &[Annotation], max_dim: u32) -> Option<RgbaImage> {
    let img = scaled(&load_rgba(path)?, max_dim);
    compose(&img, anns)
}

pub fn compose(img: &RgbaImage, anns: &[Annotation]) -> Option<RgbaImage> {
    let mut pm = rgba_to_pixmap(img)?;
    let d = Dst { x: 0.0, y: 0.0, w: img.width() as f32, h: img.height() as f32 };
    draw_all(&mut pm, anns, &d);
    Some(pixmap_to_rgba(&pm))
}

pub fn save_jpeg(img: &RgbaImage, path: &Path, quality: u8) -> std::io::Result<()> {
    let rgb = image::DynamicImage::ImageRgba8(img.clone()).to_rgb8();
    let tmp = path.with_extension("part");
    {
        let f = std::fs::File::create(&tmp)?;
        let mut w = std::io::BufWriter::new(f);
        let mut enc = image::codecs::jpeg::JpegEncoder::new_with_quality(&mut w, quality);
        enc.encode_image(&rgb).map_err(|e| std::io::Error::other(e.to_string()))?;
    }
    if std::fs::rename(&tmp, path).is_err() {
        let _ = std::fs::remove_file(path);
        std::fs::rename(&tmp, path)?;
    }
    Ok(())
}

pub fn jpeg_bytes(img: &RgbaImage, quality: u8) -> Vec<u8> {
    let rgb = image::DynamicImage::ImageRgba8(img.clone()).to_rgb8();
    let mut out = Vec::new();
    let mut enc = image::codecs::jpeg::JpegEncoder::new_with_quality(&mut out, quality);
    let _ = enc.encode_image(&rgb);
    out
}

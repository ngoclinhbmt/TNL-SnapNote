//! Xuất PDF A4 giống bản Android: ảnh dọc trái/mô tả phải, ảnh ngang trên/mô tả dưới, 2 ảnh/trang.

use crate::model::*;
use crate::render;
use ab_glyph::{Font, FontVec};
use printpdf::*;
use std::io::BufWriter;
use std::path::Path;

const PW: f32 = 595.28;
const PH: f32 = 841.89;
const M: f32 = 36.0;
const TOC_FIRST: usize = 26;
const TOC_NEXT: usize = 44;

#[derive(Clone, Copy)]
pub struct Options {
    pub cover: bool,
    pub stamps: bool,
    pub max_dim: u32,
}

fn mm(pt: f32) -> Mm {
    Mm(pt * 25.4 / 72.0)
}

fn rgb(c: u32) -> Color {
    Color::Rgb(Rgb::new(((c >> 16) & 0xff) as f32 / 255.0, ((c >> 8) & 0xff) as f32 / 255.0, (c & 0xff) as f32 / 255.0, None))
}

const BRAND: u32 = 0x0F5C63;
const RED: u32 = 0xD92D20;
const INK: u32 = 0x1C2430;
const MUTED: u32 = 0x4A5565;
const LINE: u32 = 0xDAD7D0;
const SEP: u32 = 0xEEECE7;

pub fn toc_pages(cards: &[NoteCard], opts: &Options) -> usize {
    if !opts.cover {
        return 0;
    }
    let mut topics: Vec<&str> = cards.iter().map(|c| c.topic_id.as_str()).collect();
    topics.dedup();
    let lines = topics.len() + cards.len();
    if lines <= TOC_FIRST {
        1
    } else {
        1 + (lines - TOC_FIRST).div_ceil(TOC_NEXT)
    }
}

pub fn estimate(nb: &Notebook, cards: &[NoteCard], opts: &Options) -> usize {
    toc_pages(cards, opts) + cards.iter().map(|c| nb.pages_of(&c.id)).sum::<usize>()
}

struct Ctx<'a> {
    layer: PdfLayerReference,
    reg: &'a IndirectFontRef,
    bold: &'a IndirectFontRef,
    m_reg: Option<&'static FontVec>,
    m_bold: Option<&'static FontVec>,
}

impl<'a> Ctx<'a> {
    fn width(&self, bold: bool, size: f32, s: &str) -> f32 {
        let f = if bold { self.m_bold } else { self.m_reg };
        match f {
            Some(f) => {
                let upm = f.units_per_em().unwrap_or(2048.0);
                s.chars().map(|c| f.h_advance_unscaled(f.glyph_id(c))).sum::<f32>() / upm * size
            }
            None => s.chars().count() as f32 * size * 0.5,
        }
    }
    fn text(&self, bold: bool, size: f32, color: u32, x: f32, baseline: f32, s: &str) {
        let clean: String = s.chars().map(|c| if (c as u32) < 32 { ' ' } else { c }).collect();
        self.layer.set_fill_color(rgb(color));
        self.layer.use_text(clean, size, mm(x), mm(PH - baseline), if bold { self.bold } else { self.reg });
    }
    fn fill_rect(&self, color: u32, x: f32, top: f32, w: f32, h: f32) {
        self.layer.set_fill_color(rgb(color));
        let pts = vec![
            (Point::new(mm(x), mm(PH - top)), false),
            (Point::new(mm(x + w), mm(PH - top)), false),
            (Point::new(mm(x + w), mm(PH - top - h)), false),
            (Point::new(mm(x), mm(PH - top - h)), false),
        ];
        self.layer.add_polygon(Polygon { rings: vec![pts], mode: path::PaintMode::Fill, winding_order: path::WindingOrder::NonZero });
    }
    fn stroke_rect(&self, color: u32, lw: f32, x: f32, top: f32, w: f32, h: f32) {
        self.layer.set_outline_color(rgb(color));
        self.layer.set_outline_thickness(lw);
        let pts = vec![
            (Point::new(mm(x), mm(PH - top)), false),
            (Point::new(mm(x + w), mm(PH - top)), false),
            (Point::new(mm(x + w), mm(PH - top - h)), false),
            (Point::new(mm(x), mm(PH - top - h)), false),
        ];
        self.layer.add_line(Line { points: pts, is_closed: true });
    }
    fn hline(&self, color: u32, lw: f32, x1: f32, x2: f32, top: f32) {
        self.layer.set_outline_color(rgb(color));
        self.layer.set_outline_thickness(lw);
        self.layer.add_line(Line { points: vec![(Point::new(mm(x1), mm(PH - top)), false), (Point::new(mm(x2), mm(PH - top)), false)], is_closed: false });
    }
    fn ellipsize(&self, bold: bool, size: f32, s: &str, max_w: f32) -> String {
        if self.width(bold, size, s) <= max_w {
            return s.to_string();
        }
        let mut t: Vec<char> = s.chars().collect();
        while !t.is_empty() && self.width(bold, size, &(t.iter().collect::<String>() + "…")) > max_w {
            t.pop();
        }
        t.into_iter().collect::<String>() + "…"
    }
    fn wrap(&self, size: f32, text: &str, max_w: f32) -> Vec<String> {
        let mut out = Vec::new();
        for para in text.split('\n') {
            if para.trim().is_empty() {
                out.push(String::new());
                continue;
            }
            let mut line = String::new();
            for word in para.split(' ') {
                let cand = if line.is_empty() { word.to_string() } else { format!("{line} {word}") };
                if self.width(false, size, &cand) <= max_w {
                    line = cand;
                    continue;
                }
                if !line.is_empty() {
                    out.push(std::mem::take(&mut line));
                }
                let mut w: Vec<char> = word.chars().collect();
                while self.width(false, size, &w.iter().collect::<String>()) > max_w && w.len() > 1 {
                    let mut k = w.len();
                    while k > 1 && self.width(false, size, &w[..k].iter().collect::<String>()) > max_w {
                        k -= 1;
                    }
                    out.push(w[..k].iter().collect());
                    w = w[k..].to_vec();
                }
                line = w.into_iter().collect();
            }
            out.push(line);
        }
        out
    }
}

fn fmt_date(ms: i64) -> String {
    use chrono::{Local, TimeZone};
    Local.timestamp_millis_opt(ms).single().map(|d| d.format("%d/%m/%Y · %H:%M").to_string()).unwrap_or_default()
}

pub fn export(nb: &Notebook, cards: &[NoteCard], opts: Options, out: &Path, progress: &dyn Fn(usize, usize)) -> Result<(), String> {
    let (doc, p1, l1) = PdfDocument::new("TNL SnapNote", mm(PW), mm(PH), "Layer 1");
    let dir = std::path::PathBuf::from(std::env::var("WINDIR").unwrap_or_else(|_| "C:\\Windows".into())).join("Fonts");
    let reg_path = ["arial.ttf"].iter().map(|n| dir.join(n)).find(|p| p.exists())
        .or_else(|| Some(std::path::PathBuf::from("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf")).filter(|p| p.exists()));
    let bold_path = ["arialbd.ttf", "arial.ttf"].iter().map(|n| dir.join(n)).find(|p| p.exists())
        .or_else(|| Some(std::path::PathBuf::from("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf")).filter(|p| p.exists()));
    let reg = match &reg_path {
        Some(p) => doc.add_external_font(std::fs::File::open(p).map_err(|e| e.to_string())?).map_err(|e| e.to_string())?,
        None => doc.add_builtin_font(BuiltinFont::Helvetica).map_err(|e| e.to_string())?,
    };
    let bold = match &bold_path {
        Some(p) => doc.add_external_font(std::fs::File::open(p).map_err(|e| e.to_string())?).map_err(|e| e.to_string())?,
        None => doc.add_builtin_font(BuiltinFont::HelveticaBold).map_err(|e| e.to_string())?,
    };
    let m_reg = render::font_regular();
    let m_bold = render::font_bold();

    let toc = toc_pages(cards, &opts);
    let layouts: Vec<Vec<Vec<usize>>> = cards.iter().map(|c| layout(&nb.entries_of(&c.id))).collect();
    let total = toc + layouts.iter().map(|l| l.len()).sum::<usize>();
    let mut start = Vec::new();
    let mut p = toc + 1;
    for l in &layouts {
        start.push(p);
        p += l.len();
    }

    let mut first_page = Some((p1, l1));
    let mut new_page = |doc: &PdfDocumentReference| -> PdfLayerReference {
        let (pi, li) = match first_page.take() {
            Some(x) => x,
            None => doc.add_page(mm(PW), mm(PH), "Layer 1"),
        };
        doc.get_page(pi).get_layer(li)
    };
    let mut page_no = 0usize;

    if opts.cover {
        let mut rows: Vec<(String, Option<String>)> = Vec::new();
        let mut last_topic = String::new();
        for (i, c) in cards.iter().enumerate() {
            if c.topic_id != last_topic {
                last_topic = c.topic_id.clone();
                rows.push((nb.topic(&c.topic_id).map(|t| t.name.clone()).unwrap_or_else(|| "Chủ đề".into()), None));
            }
            rows.push((c.title.clone(), Some(start[i].to_string())));
        }
        let mut idx = 0;
        for tp in 0..toc {
            page_no += 1;
            let ctx = Ctx { layer: new_page(&doc), reg: &reg, bold: &bold, m_reg, m_bold };
            let mut y = M + 10.0;
            if tp == 0 {
                ctx.text(true, 26.0, INK, M, y + 30.0, "TNL SnapNote");
                y += 52.0;
                ctx.text(false, 10.0, MUTED, M, y, &format!("Xuất ngày {} · {} thẻ · {} trang", fmt_date(now_ms()), cards.len(), total));
                y += 16.0;
                ctx.fill_rect(BRAND, M, y, PW - 2.0 * M, 2.0);
                y += 30.0;
                ctx.text(true, 15.0, INK, M, y, "Mục lục");
                y += 24.0;
            } else {
                ctx.text(true, 13.0, INK, M, y + 14.0, "Mục lục (tiếp)");
                y += 40.0;
            }
            let cap = if tp == 0 { TOC_FIRST } else { TOC_NEXT };
            let mut n = 0;
            while idx < rows.len() && n < cap {
                let (text, pg) = &rows[idx];
                match pg {
                    None => {
                        y += 6.0;
                        ctx.text(true, 12.0, BRAND, M, y, &ctx.ellipsize(true, 12.0, text, PW - 2.0 * M));
                    }
                    Some(pg) => {
                        let pgw = ctx.width(false, 11.0, pg);
                        let label = ctx.ellipsize(false, 11.0, text, PW - 2.0 * M - 60.0);
                        ctx.text(false, 11.0, INK, M + 14.0, y, &label);
                        let lx = M + 14.0 + ctx.width(false, 11.0, &label) + 6.0;
                        let dotw = ctx.width(false, 11.0, ".").max(1.0) + 1.5;
                        let count = ((PW - M - pgw - 8.0 - lx) / dotw).max(0.0) as usize;
                        ctx.text(false, 11.0, LINE, lx, y, &".".repeat(count));
                        ctx.text(false, 11.0, INK, PW - M - pgw, y, pg);
                    }
                }
                y += 17.0;
                idx += 1;
                n += 1;
            }
            footer(&ctx, page_no, total);
        }
    }

    let mut done = 0;
    for (ci, c) in cards.iter().enumerate() {
        let topic = nb.topic(&c.topic_id).map(|t| t.name.clone()).unwrap_or_default();
        let all = nb.entries_of(&c.id);
        let pages = &layouts[ci];
        for (pi, list) in pages.iter().enumerate() {
            page_no += 1;
            let ctx = Ctx { layer: new_page(&doc), reg: &reg, bold: &bold, m_reg, m_bold };
            header(&ctx, &topic, &c.title, pi + 1, pages.len());
            let top = M + 52.0;
            let bottom = PH - M - 18.0;
            if list.len() == 1 && is_full_page(all[list[0]]) {
                draw_entry(&doc, &ctx, all[list[0]], list[0] + 1, M, top, PW - 2.0 * M, bottom - top, &opts, true);
            } else {
                let gap = 18.0;
                let slot_h = (bottom - top - gap) / 2.0;
                for (si, &ei) in list.iter().enumerate() {
                    let t = top + si as f32 * (slot_h + gap);
                    draw_entry(&doc, &ctx, all[ei], ei + 1, M, t, PW - 2.0 * M, slot_h, &opts, false);
                }
                if list.len() == 2 {
                    ctx.hline(SEP, 1.0, M, PW - M, top + slot_h + gap / 2.0);
                }
            }
            footer(&ctx, page_no, total);
            done += 1;
            progress(done, total - toc);
        }
    }
    let f = std::fs::File::create(out).map_err(|e| e.to_string())?;
    doc.save(&mut BufWriter::new(f)).map_err(|e| e.to_string())?;
    Ok(())
}

fn header(ctx: &Ctx, topic: &str, title: &str, page: usize, pages: usize) {
    ctx.text(false, 8.5, MUTED, M, M + 10.0, &ctx.ellipsize(false, 8.5, &topic.to_uppercase(), PW - 2.0 * M - 80.0));
    ctx.text(true, 14.0, INK, M, M + 30.0, &ctx.ellipsize(true, 14.0, title, PW - 2.0 * M - 80.0));
    let s = format!("Trang {page} / {pages}");
    ctx.text(false, 9.5, MUTED, PW - M - ctx.width(false, 9.5, &s), M + 30.0, &s);
    ctx.fill_rect(BRAND, M, M + 38.0, PW - 2.0 * M, 1.5);
}

fn footer(ctx: &Ctx, page: usize, total: usize) {
    ctx.text(false, 7.5, MUTED, M, PH - M + 6.0, "TNL SnapNote");
    let s = format!("{page} / {total}");
    ctx.text(false, 7.5, MUTED, PW - M - ctx.width(false, 7.5, &s), PH - M + 6.0, &s);
}

#[allow(clippy::too_many_arguments)]
fn draw_entry(doc: &PdfDocumentReference, ctx: &Ctx, e: &Entry, index: usize, sx: f32, sy: f32, sw: f32, sh: f32, opts: &Options, full: bool) {
    let _ = doc;
    let img = render::render_file(&crate::repo::image_file(&e.image_file), &e.annotations, opts.max_dim);
    let iw = img.as_ref().map(|i| i.width() as f32).unwrap_or(e.width.max(1) as f32);
    let ih = img.as_ref().map(|i| i.height() as f32).unwrap_or(e.height.max(1) as f32);
    let (ix, iy, w, h, tx, ty, tw, tb);
    if ih >= iw {
        let mut hh = sh;
        let mut ww = hh * iw / ih;
        let max_w = sw * if full { 0.5 } else { 0.42 };
        if ww > max_w {
            ww = max_w;
            hh = ww * ih / iw;
        }
        ix = sx;
        iy = sy;
        w = ww;
        h = hh;
        tx = sx + ww + 16.0;
        ty = sy;
        tw = sw - ww - 16.0;
        tb = sy + sh;
    } else {
        let min_text = if full { 160.0 } else { 58.0 };
        let mut ww = sw;
        let mut hh = ww * ih / iw;
        if hh > sh - min_text {
            hh = sh - min_text;
            ww = hh * iw / ih;
        }
        ix = sx + (sw - ww) / 2.0;
        iy = sy;
        w = ww;
        h = hh;
        tx = sx;
        ty = sy + hh + 8.0;
        tw = sw;
        tb = sy + sh;
    }
    match &img {
        Some(im) => {
            let bytes = render::jpeg_bytes(im, 85);
            let xobj = ImageXObject {
                width: Px(im.width() as usize),
                height: Px(im.height() as usize),
                color_space: ColorSpace::Rgb,
                bits_per_component: ColorBits::Bit8,
                interpolate: true,
                image_data: bytes,
                image_filter: Some(ImageFilter::DCT),
                smask: None,
                clipping_bbox: None,
            };
            let dpi = im.width() as f32 * 72.0 / w;
            Image::from(xobj).add_to_layer(
                ctx.layer.clone(),
                ImageTransform { translate_x: Some(mm(ix)), translate_y: Some(mm(PH - iy - h)), dpi: Some(dpi), ..Default::default() },
            );
        }
        None => ctx.fill_rect(SEP, ix, iy, w, h),
    }
    ctx.stroke_rect(LINE, 0.8, ix, iy, w, h);

    let mut y = ty + 11.0;
    let label = format!("Ảnh {index}");
    ctx.text(true, 11.0, RED, tx, y, &label);
    if opts.stamps {
        ctx.text(false, 7.5, MUTED, tx + ctx.width(true, 11.0, &label) + 8.0, y, &fmt_date(e.created_at));
    }
    y += 8.0;
    if !e.description.trim().is_empty() {
        let avail = tb - y;
        let mut size = 10.5f32;
        let mut lines;
        loop {
            lines = ctx.wrap(size, &e.description, tw.max(40.0));
            if lines.len() as f32 * size * 1.35 <= avail || size <= 7.0 {
                break;
            }
            size -= 0.5;
        }
        let lh = size * 1.35;
        let max_lines = ((avail / lh) as usize).max(1);
        if lines.len() > max_lines {
            lines.truncate(max_lines);
            if let Some(last) = lines.last_mut() {
                *last = ctx.ellipsize(false, size, &format!("{last}…"), tw);
            }
        }
        let mut by = y + size;
        for l in &lines {
            ctx.text(false, size, INK, tx, by, l);
            by += lh;
        }
    }
}

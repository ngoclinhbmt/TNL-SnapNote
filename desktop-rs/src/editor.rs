//! Trình sửa ảnh: oval, khung, mũi tên, chữ, bút, đánh số 1-2-3, chọn lại nét để kéo/đổi cỡ/đổi màu/xoá.

use crate::model::*;
use crate::render::{self, Dst};
use crate::{app, repo, EditorWindow};
use image::RgbaImage;
use slint::{ComponentHandle, Image, Rgba8Pixel, SharedPixelBuffer, SharedString};
use std::time::Duration;
use tiny_skia::{Color, Paint, PathBuilder, Pixmap, PixmapPaint, Stroke, StrokeDash, Transform};

const PALETTE: [u32; 6] = [0xFFD92D20, 0xFFFFC21A, 0xFF1E6FE8, 0xFF17A34A, 0xFF111111, 0xFFFFFFFF];
const STROKES: [f32; 3] = [0.004, 0.006, 0.010];

pub struct Request {
    pub card_id: String,
    pub image_file: Option<String>,
    pub new_image: Option<RgbaImage>,
    pub entry_id: Option<String>,
    pub from_capture: bool,
    pub created_at: i64,
    pub anns: Vec<Annotation>,
    pub desc: String,
}

impl Request {
    pub fn existing(e: &Entry) -> Request {
        Request {
            card_id: e.card_id.clone(),
            image_file: Some(e.image_file.clone()),
            new_image: None,
            entry_id: Some(e.id.clone()),
            from_capture: false,
            created_at: e.created_at,
            anns: e.annotations.clone(),
            desc: e.description.clone(),
        }
    }
    pub fn new_image(card_id: String, img: RgbaImage, from_capture: bool) -> Request {
        Request { card_id, image_file: None, new_image: Some(img), entry_id: None, from_capture, created_at: now_ms(), anns: Vec::new(), desc: String::new() }
    }
}

#[derive(Clone, Copy)]
enum Drag {
    Move { lx: f32, ly: f32 },
    Corner { fx: f32, fy: f32 },
    ArrowEnd(usize),
    Draw,
}

enum TextTarget {
    New(f32, f32),
    Edit(usize),
}

pub struct Editor {
    win: EditorWindow,
    card_id: String,
    image_name: String,
    entry_id: Option<String>,
    from_capture: bool,
    created_at: i64,
    base: RgbaImage,
    anns: Vec<Annotation>,
    history: Vec<Vec<Annotation>>,
    tool: i32,
    color_idx: usize,
    stroke_idx: usize,
    selected: Option<usize>,
    drag: Option<Drag>,
    draft: Option<Annotation>,
    canvas_px: (u32, u32),
    scale: f32,
    fit: Dst,
    base_scaled: Option<Pixmap>,
    text_target: Option<TextTarget>,
    dirty: bool,
}

pub fn open(req: Request) {
    if app(|a| a.editor.is_some()) {
        return;
    }
    let nb = repo::snapshot();
    let Some(card) = nb.card(&req.card_id).cloned() else { return };
    // Ảnh mới: lưu JPEG ngay để có file (huỷ thì xoá).
    let (name, base) = match (&req.image_file, req.new_image) {
        (Some(f), _) => match render::load_rgba(&repo::image_file(f)) {
            Some(b) => (f.clone(), b),
            None => {
                crate::banner("Không mở được ảnh", true);
                return;
            }
        },
        (None, Some(img)) => {
            let name = format!("img_{}_{}.jpg", now_ms(), &uuid::Uuid::new_v4().to_string()[..6]);
            if render::save_jpeg(&img, &repo::image_file(&name), 92).is_err() {
                crate::banner("Không lưu được ảnh chụp", true);
                return;
            }
            (name, img)
        }
        _ => return,
    };
    let entries = nb.entries_of(&card.id);
    let index = match &req.entry_id {
        Some(id) => entries.iter().position(|e| &e.id == id).map(|i| i + 1).unwrap_or(1),
        None => entries.len() + 1,
    };
    let topic = nb.topic(&card.topic_id).map(|t| t.name.clone()).unwrap_or_default();
    let w = EditorWindow::new().expect("editor window");
    w.set_head(SharedString::from(format!("Ảnh {index} · {}", card.title)));
    w.set_sub(SharedString::from(format!("{topic} · {}×{}px · Ctrl+Z hoàn tác · Delete xoá nét đang chọn", base.width(), base.height())));
    w.set_desc(SharedString::from(req.desc.clone()));
    w.set_from_capture(req.from_capture);
    w.set_is_new(req.entry_id.is_none());
    w.set_tool(1);
    w.set_stroke_idx(1);
    app(|a| w.set_win_icon(a.icon.clone()));

    w.on_pick_tool(|t| ed(|e| {
        e.tool = t;
        if t != 0 {
            e.selected = None;
        }
        e.dirty = true;
    }));
    w.on_pick_color(|i| ed(|e| {
        e.color_idx = i.clamp(0, 5) as usize;
        if let Some(s) = e.selected {
            e.snapshot();
            if let Some(a) = e.anns.get_mut(s) {
                restyle(a, Some(PALETTE[e.color_idx] as i32 as i64), None, None);
            }
        }
        e.dirty = true;
    }));
    w.on_cycle_stroke(|| ed(|e| {
        e.stroke_idx = (e.stroke_idx + 1) % STROKES.len();
        if let Some(s) = e.selected {
            e.snapshot();
            let (sw, si) = (STROKES[e.stroke_idx], e.stroke_idx);
            if let Some(a) = e.anns.get_mut(s) {
                restyle(a, None, Some(sw), Some(si));
            }
        }
        e.dirty = true;
    }));
    w.on_undo(|| ed(|e| e.undo()));
    w.on_delete_sel(|| ed(|e| e.delete_selected()));
    w.on_ptr_down(|x, y| ed(|e| e.down(x, y)));
    w.on_ptr_move(|x, y| ed(|e| e.moved(x, y)));
    w.on_ptr_up(|x, y| ed(|e| e.up(x, y)));
    w.on_ptr_double(|x, y| ed(|e| e.double(x, y)));
    w.on_text_ok(|t| ed(|e| e.text_ok(t.to_string())));
    w.on_text_cancel(|| ed(|e| {
        e.text_target = None;
        e.win.set_text_open(false);
    }));
    w.on_save(save);
    w.on_discard(discard);
    w.window().on_close_requested(|| {
        ed(|e| e.win.set_discard_open(true));
        slint::CloseRequestResponse::KeepWindowShown
    });

    let editor = Editor {
        win: w,
        card_id: card.id.clone(),
        image_name: name,
        entry_id: req.entry_id,
        from_capture: req.from_capture,
        created_at: req.created_at,
        base,
        anns: req.anns,
        history: Vec::new(),
        tool: 1,
        color_idx: 0,
        stroke_idx: 1,
        selected: None,
        drag: None,
        draft: None,
        canvas_px: (0, 0),
        scale: 1.0,
        fit: Dst { x: 0.0, y: 0.0, w: 1.0, h: 1.0 },
        base_scaled: None,
        text_target: None,
        dirty: true,
    };
    let _ = editor.win.show();
    app(|a| a.editor = Some(editor));
}

fn ed(f: impl FnOnce(&mut Editor)) {
    app(|a| {
        if let Some(e) = &mut a.editor {
            f(e);
        }
    })
}

/// Gọi định kỳ: theo dõi cỡ khung vẽ, vẽ lại khi cần.
pub fn tick() {
    ed(|e| {
        let sc = e.win.window().scale_factor();
        let w = (e.win.get_canvas_w() * sc).round().max(0.0) as u32;
        let h = (e.win.get_canvas_h() * sc).round().max(0.0) as u32;
        if (w, h) != e.canvas_px || sc != e.scale {
            e.canvas_px = (w, h);
            e.scale = sc;
            e.relayout();
            e.dirty = true;
        }
        if e.dirty {
            e.render();
            e.dirty = false;
        }
    });
}

fn save(next: bool) {
    let res = app(|a| {
        let e = a.editor.as_mut()?;
        let desc = e.win.get_desc().to_string();
        let nb = repo::snapshot();
        let entry_id = match &e.entry_id {
            None => {
                if !can_add(&nb.entries_of(&e.card_id), desc_len(&desc)) {
                    e.win.set_error(SharedString::from("Thẻ con đã đủ 100 trang – tạo thẻ con mới"));
                    return None;
                }
                None
            }
            Some(id) => Some(id.clone()),
        };
        Some((
            e.card_id.clone(),
            e.image_name.clone(),
            e.base.width(),
            e.base.height(),
            desc,
            e.anns.clone(),
            e.created_at,
            entry_id,
            e.from_capture,
            a.prefs.auto_copy,
        ))
    });
    let Some((card, image, w, h, desc, anns, created, entry_id, from_capture, auto_copy)) = res else { return };
    let new_id = match &entry_id {
        None => repo::add_entry(&card, &image, w, h, &desc, anns.clone(), created),
        Some(id) => {
            repo::update_entry(id, &desc, anns.clone());
            id.clone()
        }
    };
    if auto_copy {
        let base = app(|a| a.editor.as_ref().map(|e| e.base.clone()));
        if let Some(b) = base.and_then(|b| render::compose(&b, &anns)) {
            crate::copy_to_clipboard(&b);
        }
    }
    close();
    app(|a| {
        a.selected_card = Some(card.clone());
        a.selected_entry = Some(new_id);
        a.prefs.last_card_id = Some(card);
        a.prefs.save();
        a.dirty = true;
    });
    if !(from_capture && next) {
        crate::show_main();
    }
}

fn discard() {
    let info = app(|a| a.editor.as_ref().map(|e| (e.entry_id.is_none(), e.image_name.clone(), e.from_capture)));
    let Some((is_new, name, from_capture)) = info else { return };
    if is_new {
        let _ = std::fs::remove_file(repo::image_file(&name));
    }
    close();
    if !from_capture {
        crate::show_main();
    }
}

fn close() {
    let e = app(|a| a.editor.take());
    if let Some(e) = e {
        let _ = e.win.hide();
        slint::Timer::single_shot(Duration::from_millis(10), move || drop(e));
    }
}

fn dist_seg(px: f32, py: f32, x1: f32, y1: f32, x2: f32, y2: f32) -> f32 {
    let (dx, dy) = (x2 - x1, y2 - y1);
    let l2 = dx * dx + dy * dy;
    let t = if l2 == 0.0 { 0.0 } else { (((px - x1) * dx + (py - y1) * dy) / l2).clamp(0.0, 1.0) };
    ((px - x1 - t * dx).powi(2) + (py - y1 - t * dy).powi(2)).sqrt()
}

impl Editor {
    fn snapshot(&mut self) {
        self.history.push(self.anns.clone());
        self.win.set_can_undo(true);
    }

    fn commit(&mut self, list: Vec<Annotation>) {
        self.snapshot();
        self.anns = list;
        self.sync_ui();
    }

    fn sync_ui(&mut self) {
        self.win.set_can_undo(!self.history.is_empty());
        self.win.set_has_selection(self.tool == 0 && self.selected.is_some());
        self.win.set_next_number(SharedString::from(next_number(&self.anns).to_string()));
        self.win.set_tool(self.tool);
        self.win.set_color_idx(self.color_idx as i32);
        self.win.set_stroke_idx(self.stroke_idx as i32);
        self.dirty = true;
    }

    fn undo(&mut self) {
        if let Some(last) = self.history.pop() {
            self.anns = last;
            self.selected = None;
            self.sync_ui();
        }
    }

    fn delete_selected(&mut self) {
        let Some(s) = self.selected else { return };
        if s >= self.anns.len() {
            return;
        }
        let mut list = self.anns.clone();
        list.remove(s);
        renumber(&mut list);
        self.selected = None;
        self.commit(list);
    }

    fn relayout(&mut self) {
        let (w, h) = self.canvas_px;
        let pad = 16.0 * self.scale;
        let (iw, ih) = (self.base.width() as f32, self.base.height() as f32);
        let (aw, ah) = (w as f32 - pad * 2.0, h as f32 - pad * 2.0);
        if aw < 4.0 || ah < 4.0 || iw < 1.0 || ih < 1.0 {
            self.base_scaled = None;
            return;
        }
        let s = (aw / iw).min(ah / ih).min(2.0);
        let (fw, fh) = ((iw * s).round().max(1.0), (ih * s).round().max(1.0));
        self.fit = Dst { x: ((w as f32 - fw) / 2.0).round(), y: ((h as f32 - fh) / 2.0).round(), w: fw, h: fh };
        let resized = image::imageops::resize(&self.base, fw as u32, fh as u32, image::imageops::FilterType::Triangle);
        self.base_scaled = render::rgba_to_pixmap(&resized);
    }

    fn tol(&self) -> f32 {
        12.0 * self.scale
    }

    fn norm(&self, px: f32, py: f32) -> (f32, f32) {
        (((px - self.fit.x) / self.fit.w).clamp(0.0, 1.0), ((py - self.fit.y) / self.fit.h).clamp(0.0, 1.0))
    }

    fn hit(&self, px: f32, py: f32) -> Option<usize> {
        let tol = self.tol();
        for i in (0..self.anns.len()).rev() {
            let a = &self.anns[i];
            match a.kind.as_str() {
                "ARROW" | "PEN" => {
                    let p = &a.pts;
                    let mut j = 0;
                    while j + 3 < p.len() {
                        let d = dist_seg(px, py, self.fit.sx(p[j]), self.fit.sy(p[j + 1]), self.fit.sx(p[j + 2]), self.fit.sy(p[j + 3]));
                        if d < tol {
                            return Some(i);
                        }
                        j += 2;
                    }
                }
                _ => {
                    let (l, t, r, b) = render::bounds(a, &self.fit);
                    if px >= l - tol && px <= r + tol && py >= t - tol && py <= b + tol {
                        return Some(i);
                    }
                }
            }
        }
        None
    }

    /// Tay nắm (toạ độ pixmap, kiểu kéo) của nét đang chọn.
    fn handles(&self, i: usize) -> Vec<((f32, f32), Drag)> {
        let Some(a) = self.anns.get(i) else { return Vec::new() };
        let p = &a.pts;
        let f = &self.fit;
        match a.kind.as_str() {
            "RECT" | "OVAL" if p.len() >= 4 => {
                let (l, r, t, b) = (p[0].min(p[2]), p[0].max(p[2]), p[1].min(p[3]), p[1].max(p[3]));
                vec![
                    ((f.sx(l), f.sy(t)), Drag::Corner { fx: r, fy: b }),
                    ((f.sx(r), f.sy(t)), Drag::Corner { fx: l, fy: b }),
                    ((f.sx(l), f.sy(b)), Drag::Corner { fx: r, fy: t }),
                    ((f.sx(r), f.sy(b)), Drag::Corner { fx: l, fy: t }),
                ]
            }
            "ARROW" if p.len() >= 4 => vec![((f.sx(p[0]), f.sy(p[1])), Drag::ArrowEnd(0)), ((f.sx(p[2]), f.sy(p[3])), Drag::ArrowEnd(1))],
            _ => Vec::new(),
        }
    }

    fn down(&mut self, lx: f32, ly: f32) {
        let (px, py) = (lx * self.scale, ly * self.scale);
        let (nx, ny) = self.norm(px, py);
        let color = PALETTE[self.color_idx] as i32 as i64;
        let sw = STROKES[self.stroke_idx];
        match self.tool {
            0 => {
                if let Some(s) = self.selected {
                    let tol = self.tol() * 1.4;
                    if let Some((_, d)) = self.handles(s).into_iter().find(|((hx, hy), _)| ((hx - px).powi(2) + (hy - py).powi(2)).sqrt() < tol) {
                        self.snapshot();
                        self.drag = Some(d);
                        return;
                    }
                }
                self.selected = self.hit(px, py);
                if self.selected.is_some() {
                    self.snapshot();
                    self.drag = Some(Drag::Move { lx: nx, ly: ny });
                } else {
                    self.drag = None;
                }
                self.sync_ui();
            }
            4 => {
                self.text_target = Some(TextTarget::New(nx, ny));
                self.win.set_text_value(SharedString::from(""));
                self.win.set_text_open(true);
            }
            6 => {
                let mut list = self.anns.clone();
                list.push(Annotation {
                    kind: "NUMBER".into(),
                    color,
                    stroke_w: sw,
                    pts: vec![nx, ny],
                    text: next_number(&self.anns).to_string(),
                    text_size: NUMBER_RADIUS * (0.75 + self.stroke_idx as f32 * 0.25),
                });
                self.commit(list);
            }
            t => {
                let kind = match t {
                    1 => "OVAL",
                    2 => "RECT",
                    3 => "ARROW",
                    _ => "PEN",
                };
                let pts = if kind == "PEN" { vec![nx, ny] } else { vec![nx, ny, nx, ny] };
                self.draft = Some(Annotation { kind: kind.into(), color, stroke_w: sw, pts, text: String::new(), text_size: 0.045 });
                self.drag = Some(Drag::Draw);
            }
        }
    }

    fn moved(&mut self, lx: f32, ly: f32) {
        let Some(drag) = self.drag else { return };
        let (nx, ny) = self.norm(lx * self.scale, ly * self.scale);
        match drag {
            Drag::Draw => {
                if let Some(d) = &mut self.draft {
                    if d.kind == "PEN" {
                        d.pts.push(nx);
                        d.pts.push(ny);
                    } else {
                        d.pts[2] = nx;
                        d.pts[3] = ny;
                    }
                }
            }
            Drag::Move { lx: ox, ly: oy } => {
                if let Some(s) = self.selected {
                    if let Some(a) = self.anns.get_mut(s) {
                        move_ann(a, nx - ox, ny - oy);
                    }
                    self.drag = Some(Drag::Move { lx: nx, ly: ny });
                }
            }
            Drag::Corner { fx, fy } => {
                if let Some(a) = self.selected.and_then(|s| self.anns.get_mut(s)) {
                    a.pts = vec![fx, fy, nx, ny];
                }
            }
            Drag::ArrowEnd(i) => {
                if let Some(a) = self.selected.and_then(|s| self.anns.get_mut(s)) {
                    if a.pts.len() >= 4 {
                        a.pts[i * 2] = nx;
                        a.pts[i * 2 + 1] = ny;
                    }
                }
            }
        }
        self.dirty = true;
    }

    fn up(&mut self, _lx: f32, _ly: f32) {
        if let Some(Drag::Draw) = self.drag {
            if let Some(d) = self.draft.take() {
                let ok = if d.kind == "PEN" {
                    d.pts.len() >= 4
                } else {
                    (d.pts[2] - d.pts[0]).abs() > 0.005 || (d.pts[3] - d.pts[1]).abs() > 0.005
                };
                if ok {
                    let mut list = self.anns.clone();
                    list.push(d);
                    self.commit(list);
                }
            }
        }
        self.drag = None;
        self.dirty = true;
    }

    fn double(&mut self, lx: f32, ly: f32) {
        if self.tool != 0 {
            return;
        }
        let (px, py) = (lx * self.scale, ly * self.scale);
        if let Some(i) = self.hit(px, py) {
            if self.anns[i].kind == "TEXT" {
                self.selected = Some(i);
                self.text_target = Some(TextTarget::Edit(i));
                self.win.set_text_value(SharedString::from(self.anns[i].text.clone()));
                self.win.set_text_open(true);
            }
        }
    }

    fn text_ok(&mut self, t: String) {
        self.win.set_text_open(false);
        let t = t.trim().to_string();
        match self.text_target.take() {
            Some(TextTarget::New(x, y)) if !t.is_empty() => {
                let mut list = self.anns.clone();
                list.push(Annotation {
                    kind: "TEXT".into(),
                    color: PALETTE[self.color_idx] as i32 as i64,
                    stroke_w: STROKES[self.stroke_idx],
                    pts: vec![x, y],
                    text: t,
                    text_size: 0.04 + self.stroke_idx as f32 * 0.008,
                });
                self.commit(list);
            }
            Some(TextTarget::Edit(i)) if i < self.anns.len() => {
                let mut list = self.anns.clone();
                if t.is_empty() {
                    list.remove(i);
                    self.selected = None;
                } else {
                    list[i].text = t;
                }
                self.commit(list);
            }
            _ => {}
        }
    }

    fn render(&mut self) {
        let (w, h) = self.canvas_px;
        if w < 4 || h < 4 {
            return;
        }
        let Some(mut pm) = Pixmap::new(w, h) else { return };
        pm.fill(Color::from_rgba8(0x1C, 0x24, 0x30, 255));
        if let Some(bs) = &self.base_scaled {
            pm.draw_pixmap(self.fit.x as i32, self.fit.y as i32, bs.as_ref(), &PixmapPaint::default(), Transform::identity(), None);
        }
        render::draw_all(&mut pm, &self.anns, &self.fit);
        if let Some(d) = &self.draft {
            render::draw_one(&mut pm, d, &self.fit);
        }
        if self.tool == 0 {
            if let Some(s) = self.selected.filter(|s| *s < self.anns.len()) {
                let hp = 6.0 * self.scale;
                let (l, t, r, b) = render::bounds(&self.anns[s], &self.fit);
                if let Some(rect) = tiny_skia::Rect::from_ltrb(l - hp, t - hp, r.max(l + 1.0) + hp, b.max(t + 1.0) + hp) {
                    let path = PathBuilder::from_rect(rect);
                    let mut p = Paint::default();
                    p.set_color_rgba8(255, 255, 255, 255);
                    p.anti_alias = true;
                    let st = Stroke { width: 1.5 * self.scale, dash: StrokeDash::new(vec![8.0 * self.scale, 5.0 * self.scale], 0.0), ..Default::default() };
                    pm.stroke_path(&path, &p, &st, Transform::identity(), None);
                }
                for ((hx, hy), _) in self.handles(s) {
                    if let Some(c) = PathBuilder::from_circle(hx, hy, 7.0 * self.scale) {
                        let mut f = Paint::default();
                        f.anti_alias = true;
                        f.set_color_rgba8(255, 255, 255, 255);
                        pm.fill_path(&c, &f, tiny_skia::FillRule::Winding, Transform::identity(), None);
                        f.set_color_rgba8(0x0F, 0x5C, 0x63, 255);
                        pm.stroke_path(&c, &f, &Stroke { width: 2.5 * self.scale, ..Default::default() }, Transform::identity(), None);
                    }
                }
            }
        }
        let img = Image::from_rgba8_premultiplied(SharedPixelBuffer::<Rgba8Pixel>::clone_from_slice(pm.data(), w, h));
        self.win.set_canvas(img);
    }
}

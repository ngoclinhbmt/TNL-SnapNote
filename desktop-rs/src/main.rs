#![cfg_attr(windows, windows_subsystem = "windows")]
//! TNL SnapNote cho Windows – bản viết lại bằng Rust + Slint (b5).

mod editor;
mod model;
mod net;
mod pdf;
mod platform;
mod prefs;
mod render;
mod repo;
mod sync;

use model::*;
use platform::Action;
use prefs::Prefs;
use slint::{ComponentHandle, Image, ModelRc, Rgba8Pixel, SharedPixelBuffer, SharedString, VecModel};
use std::cell::RefCell;
use std::collections::{HashMap, HashSet};
use std::rc::Rc;
use std::sync::mpsc::{channel, Receiver, Sender};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

slint::include_modules!();

pub const VERSION: &str = concat!("b5-", env!("TNL_COMMIT"));

// ---------------- Trạng thái app (luồng giao diện) ----------------

pub struct App {
    pub prefs: Prefs,
    pub icon: Image,
    pub main: Option<MainWindow>,
    pub editor: Option<editor::Editor>,
    pub region: Option<RegionState>,
    pub settings: Option<SettingsWindow>,
    pub export: Option<ExportState>,
    pub conflict: Option<(ConflictWindow, net::UserInfo, String)>,
    pub selected_card: Option<String>,
    pub selected_entry: Option<String>,
    pub collapsed: HashSet<String>,
    tree_map: Vec<(i32, String, String)>,
    move_ids: Vec<String>,
    desc_loaded: Option<(String, i64)>,
    last_rev: u64,
    last_sync_msg: String,
    thumbs: HashMap<String, Image>,
    thumb_pending: HashSet<String>,
    thumb_tx: Sender<ThumbReq>,
    thumb_rx: Receiver<ThumbResp>,
    pub capture_busy: bool,
    hotkeys: Option<platform::Hotkeys>,
    tray: Option<platform::Tray>,
    pub hotkey_error: String,
    banner: Option<(String, bool, Instant)>,
    pub signing_in: bool,
    prompt: Option<Box<dyn Fn(String)>>,
    confirm: Option<Box<dyn Fn()>>,
    dirty: bool,
}

pub struct RegionState {
    win: RegionWindow,
    shot: image::RgbaImage,
    card_id: String,
    start: Option<(f32, f32)>,
    was_visible: bool,
}

pub struct ExportState {
    win: ExportWindow,
    sel: HashSet<String>,
    map: Vec<(i32, String)>,
    job: Option<Arc<Mutex<(usize, usize, Option<Result<std::path::PathBuf, String>>)>>>,
}

struct ThumbReq {
    key: String,
    path: std::path::PathBuf,
    anns: Vec<Annotation>,
    max: u32,
}
struct ThumbResp {
    key: String,
    w: u32,
    h: u32,
    data: Vec<u8>,
}

thread_local! {
    static APP: RefCell<Option<App>> = const { RefCell::new(None) };
}

/// Chạy với trạng thái app. Không gọi lồng nhau.
pub fn app<R>(f: impl FnOnce(&mut App) -> R) -> R {
    APP.with(|a| f(a.borrow_mut().as_mut().expect("app")))
}

pub fn to_image(img: &image::RgbaImage) -> Image {
    Image::from_rgba8_premultiplied(SharedPixelBuffer::<Rgba8Pixel>::clone_from_slice(img.as_raw(), img.width(), img.height()))
}

fn s(x: impl Into<SharedString>) -> SharedString {
    x.into()
}

pub fn banner(text: &str, error: bool) {
    app(|a| {
        a.banner = Some((text.to_string(), error, Instant::now()));
        a.dirty = true;
    });
}

// ---------------- Cửa sổ chính (mở khi cần, đóng là giải phóng) ----------------

pub fn show_main() {
    let created = app(|a| a.main.is_none());
    if created {
        let w = MainWindow::new().expect("main window");
        wire_main(&w);
        w.window().on_close_requested(|| {
            slint::Timer::single_shot(Duration::from_millis(10), || {
                app(|a| {
                    a.main = None;
                    a.thumbs.clear();
                });
            });
            slint::CloseRequestResponse::HideWindow
        });
        app(|a| {
            w.set_win_icon(a.icon.clone());
            a.main = Some(w);
            a.desc_loaded = None;
        });
    }
    refresh_main();
    app(|a| {
        if let Some(m) = &a.main {
            let _ = m.show();
        }
    });
}

fn wire_main(w: &MainWindow) {
    w.on_capture_region(|| start_capture(true, 0));
    w.on_capture_full(|| start_capture(false, 0));
    w.on_paste(paste_clipboard);
    w.on_sync_now(|| sync::request(0));
    w.on_open_export(|| {
        let pre: Vec<String> = app(|a| a.selected_card.clone().into_iter().collect());
        open_export(pre);
    });
    w.on_open_settings(open_settings);
    w.on_tree_click(|i| {
        let item = app(|a| a.tree_map.get(i as usize).cloned());
        let Some((kind, id, topic)) = item else { return };
        match kind {
            0 => app(|a| {
                if !a.collapsed.remove(&id) {
                    a.collapsed.insert(id);
                }
                a.dirty = true;
            }),
            1 => app(|a| {
                a.selected_card = Some(id.clone());
                a.selected_entry = None;
                a.prefs.last_card_id = Some(id);
                a.prefs.save();
                a.dirty = true;
            }),
            _ => ask_name("Thêm thẻ con", "", move |name| {
                let cid = repo::add_card(&topic, &name);
                app(|a| {
                    a.selected_card = Some(cid);
                    a.dirty = true;
                });
            }),
        }
    });
    w.on_tree_action(|i, act| {
        let item = app(|a| a.tree_map.get(i as usize).cloned());
        let Some((kind, id, _topic)) = item else { return };
        let nb = repo::snapshot();
        match (kind, act.as_str()) {
            (0, "add-card") => {
                let tid = id.clone();
                ask_name("Thêm thẻ con", "", move |name| {
                    let cid = repo::add_card(&tid, &name);
                    app(|a| {
                        a.selected_card = Some(cid);
                        a.dirty = true;
                    });
                })
            }
            (0, "rename") => {
                let cur = nb.topic(&id).map(|t| t.name.clone()).unwrap_or_default();
                ask_name("Đổi tên thẻ chính", &cur, move |name| repo::rename_topic(&id, &name))
            }
            (0, "delete") => {
                let name = nb.topic(&id).map(|t| t.name.clone()).unwrap_or_default();
                ask_confirm(&format!("Xoá thẻ chính \"{name}\" cùng toàn bộ thẻ con và ảnh bên trong?"), move || repo::delete_topic(&id))
            }
            (1, "rename") => {
                let cur = nb.card(&id).map(|c| c.title.clone()).unwrap_or_default();
                ask_name("Đổi tên thẻ con", &cur, move |name| repo::rename_card(&id, &name))
            }
            (1, "export") => open_export(vec![id]),
            (1, "delete") => {
                let title = nb.card(&id).map(|c| c.title.clone()).unwrap_or_default();
                let n = nb.entries_of(&id).len();
                ask_confirm(&format!("Xoá thẻ con \"{title}\" và {n} ảnh?"), move || {
                    repo::delete_card(&id);
                    app(|a| {
                        if a.selected_card.as_deref() == Some(id.as_str()) {
                            a.selected_card = None;
                            a.selected_entry = None;
                        }
                    });
                })
            }
            _ => {}
        }
    });
    w.on_add_topic(|| {
        ask_name("Thêm thẻ chính (chủ đề)", "", |name| {
            repo::add_topic(&name);
        })
    });
    w.on_slot_click(|id| {
        app(|a| {
            a.selected_entry = Some(id.to_string());
            a.dirty = true;
        })
    });
    w.on_edit_selected(|| {
        let id = app(|a| a.selected_entry.clone());
        if let Some(id) = id {
            if let Some(e) = repo::snapshot().entry(&id).cloned() {
                editor::open(editor::Request::existing(&e));
            }
        }
    });
    w.on_save_desc(|text| {
        let id = app(|a| a.selected_entry.clone());
        if let Some(id) = id {
            if let Some(e) = repo::snapshot().entry(&id).cloned() {
                repo::update_entry(&id, &text, e.annotations);
                banner("Đã lưu mô tả", false);
            }
        }
    });
    w.on_move_up(|| {
        if let Some(id) = app(|a| a.selected_entry.clone()) {
            repo::move_entry(&id, -1);
        }
    });
    w.on_move_down(|| {
        if let Some(id) = app(|a| a.selected_entry.clone()) {
            repo::move_entry(&id, 1);
        }
    });
    w.on_move_to(|i| {
        let (eid, cid) = app(|a| (a.selected_entry.clone(), a.move_ids.get(i as usize).cloned()));
        if let (Some(eid), Some(cid)) = (eid, cid) {
            let nb = repo::snapshot();
            let len = nb.entry(&eid).map(|e| desc_len(&e.description)).unwrap_or(0);
            if !can_add(&nb.entries_of(&cid), len) {
                banner("Thẻ con đó đã đủ 100 trang", true);
                return;
            }
            repo::move_entry_to_card(&eid, &cid);
            app(|a| {
                a.selected_card = Some(cid);
                a.dirty = true;
            });
        }
    });
    w.on_delete_selected(|| {
        let id = app(|a| a.selected_entry.clone());
        if let Some(id) = id {
            ask_confirm("Xoá ảnh này? Ảnh và mô tả sẽ bị xoá ở mọi máy đã đồng bộ.", move || {
                repo::delete_entry(&id);
                app(|a| a.selected_entry = None);
            });
        }
    });
    w.on_prompt_ok(|v| {
        let cb = app(|a| {
            if let Some(m) = &a.main {
                m.set_prompt_open(false);
            }
            a.prompt.take()
        });
        if let Some(cb) = cb {
            if !v.trim().is_empty() {
                cb(v.to_string());
            }
        }
    });
    w.on_prompt_cancel(|| {
        app(|a| {
            a.prompt = None;
            if let Some(m) = &a.main {
                m.set_prompt_open(false);
            }
        })
    });
    w.on_confirm_ok(|| {
        let cb = app(|a| {
            if let Some(m) = &a.main {
                m.set_confirm_open(false);
            }
            a.confirm.take()
        });
        if let Some(cb) = cb {
            cb();
        }
    });
    w.on_confirm_cancel(|| {
        app(|a| {
            a.confirm = None;
            if let Some(m) = &a.main {
                m.set_confirm_open(false);
            }
        })
    });
}

fn ask_name(title: &str, initial: &str, ok: impl Fn(String) + 'static) {
    app(|a| {
        if let Some(m) = &a.main {
            m.set_prompt_title(s(title));
            m.set_prompt_value(s(initial));
            m.set_prompt_open(true);
        }
        a.prompt = Some(Box::new(ok));
    });
}

fn ask_confirm(text: &str, ok: impl Fn() + 'static) {
    app(|a| {
        if let Some(m) = &a.main {
            m.set_confirm_text(s(text));
            m.set_confirm_open(true);
        }
        a.confirm = Some(Box::new(ok));
    });
}

fn thumb_key(e: &Entry, max: u32) -> String {
    format!("{}:{}:{}", e.id, e.updated_at, max)
}

fn thumb(a: &mut App, e: &Entry, max: u32) -> Image {
    let key = thumb_key(e, max);
    if let Some(i) = a.thumbs.get(&key) {
        return i.clone();
    }
    if a.thumb_pending.insert(key.clone()) {
        let _ = a.thumb_tx.send(ThumbReq { key, path: repo::image_file(&e.image_file), anns: e.annotations.clone(), max });
    }
    Image::default()
}

pub fn target_card(a: &App, nb: &Notebook) -> Option<String> {
    a.selected_card.clone().or_else(|| a.prefs.last_card_id.clone()).filter(|id| nb.card(id).is_some())
}

fn sync_text(a: &App) -> (String, bool) {
    let st = sync::status();
    match &a.prefs.account_email {
        None => ("Chưa đăng nhập – chỉ lưu trên máy".into(), false),
        Some(email) => {
            if st.running {
                (st.message.unwrap_or_else(|| "Đang đồng bộ…".into()), false)
            } else if let Some(m) = st.message {
                (format!("{email} · {m}"), st.error)
            } else if st.last_at > 0 {
                use chrono::TimeZone;
                let t = chrono::Local.timestamp_millis_opt(st.last_at).single().map(|d| d.format("%H:%M %d/%m").to_string()).unwrap_or_default();
                (format!("Google Drive · {email} · {t}"), false)
            } else {
                (format!("{email} · chưa đồng bộ"), false)
            }
        }
    }
}

pub fn refresh_main() {
    let nb = repo::snapshot();
    app(|a| {
        let Some(m) = a.main.as_ref().map(|m| m.clone_strong()) else { return };
        // cây thẻ
        let mut rows = Vec::new();
        let mut map = Vec::new();
        for t in &nb.topics {
            let open = !a.collapsed.contains(&t.id);
            let cards = nb.cards_of(&t.id);
            rows.push(TreeRow {
                kind: 0,
                id: s(&t.id),
                title: s(&t.name),
                sub: s(format!("{} thẻ con", cards.len())),
                tint: slint::Color::from_argb_encoded(t.color as u32),
                selected: false,
                warn: false,
                open,
                progress: 0.0,
            });
            map.push((0, t.id.clone(), t.id.clone()));
            if open {
                for c in cards {
                    let pages = nb.pages_of(&c.id);
                    rows.push(TreeRow {
                        kind: 1,
                        id: s(&c.id),
                        title: s(&c.title),
                        sub: s(format!("{pages}/{MAX_PAGES}")),
                        tint: slint::Color::default(),
                        selected: a.selected_card.as_deref() == Some(c.id.as_str()),
                        warn: pages >= WARN_PAGES,
                        open: false,
                        progress: pages as f32 / MAX_PAGES as f32,
                    });
                    map.push((1, c.id.clone(), t.id.clone()));
                }
                rows.push(TreeRow { kind: 2, id: s(""), title: s(""), sub: s(""), tint: slint::Color::default(), selected: false, warn: false, open: false, progress: 0.0 });
                map.push((2, String::new(), t.id.clone()));
            }
        }
        a.tree_map = map;
        m.set_tree(ModelRc::new(VecModel::from(rows)));

        // thanh trên
        let target = target_card(a, &nb);
        let target_text = match target.as_ref().and_then(|id| nb.card(id)) {
            Some(c) => format!(
                "{} › {} · {}/{} trang",
                nb.topic(&c.topic_id).map(|t| t.name.clone()).unwrap_or_default(),
                c.title,
                nb.pages_of(&c.id),
                MAX_PAGES
            ),
            None => "Chưa chọn thẻ con".into(),
        };
        m.set_target_text(s(target_text));
        let (st, se) = sync_text(a);
        m.set_sync_text(s(st));
        m.set_sync_error(se);
        m.set_signed_in(a.prefs.account_email.is_some());
        m.set_hk_region(s(a.prefs.hotkey_region.label()));
        m.set_hk_full(s(a.prefs.hotkey_full.label()));
        let (bt, be) = match (&a.banner, a.hotkey_error.is_empty()) {
            (Some((t, e, _)), _) => (t.clone(), *e),
            (None, false) => (a.hotkey_error.clone(), true),
            _ => (String::new(), false),
        };
        m.set_banner(s(bt));
        m.set_banner_error(be);
        m.set_empty_hint(s(format!(
            "Chọn một thẻ con bên trái.\nẢnh chụp bằng {} sẽ được thêm vào thẻ con đang chọn.",
            a.prefs.hotkey_region.label()
        )));

        // trang A4
        let card = a.selected_card.as_ref().and_then(|id| nb.card(id)).cloned();
        m.set_has_card(card.is_some());
        let mut pages_rows = Vec::new();
        if let Some(c) = &card {
            let entries = nb.entries_of(&c.id);
            let layout = layout(&entries);
            m.set_card_info(s(format!("{} · {} ảnh · {}/{} trang A4", c.title, entries.len(), layout.len(), MAX_PAGES)));
            let n = layout.len();
            for (pi, list) in layout.iter().enumerate() {
                let mk = |a: &mut App, i: usize| -> SlotItem {
                    let e = entries[i];
                    SlotItem {
                        id: s(&e.id),
                        label: s(format!("Ảnh {}", i + 1)),
                        desc: s(&e.description),
                        thumb: thumb(a, e, 360),
                        portrait: e.is_portrait(),
                        selected: a.selected_entry.as_deref() == Some(e.id.as_str()),
                        ratio: e.width.max(1) as f32 / e.height.max(1) as f32,
                    }
                };
                let first = mk(a, list[0]);
                let second = if list.len() > 1 { Some(mk(a, list[1])) } else { None };
                pages_rows.push(PageRow {
                    title: s(&c.title),
                    number: s(format!("Trang {} / {}", pi + 1, n)),
                    a: first,
                    has_b: second.is_some(),
                    b: second.unwrap_or_default(),
                    full: list.len() == 1 && is_full_page(entries[list[0]]),
                });
            }
        }
        m.set_pages(ModelRc::new(VecModel::from(pages_rows)));

        // ảnh đang chọn
        let sel = a.selected_entry.as_ref().and_then(|id| nb.entry(id)).cloned();
        m.set_has_sel(sel.is_some());
        if let Some(e) = sel {
            let list = nb.entries_of(&e.card_id);
            let idx = list.iter().position(|x| x.id == e.id).unwrap_or(0);
            m.set_sel_title(s(format!("Ảnh {} · đang chọn", idx + 1)));
            let img = thumb(a, &e, 900);
            m.set_sel_image(img);
            if a.desc_loaded.as_ref() != Some(&(e.id.clone(), e.updated_at)) {
                m.set_sel_desc(s(&e.description));
                a.desc_loaded = Some((e.id.clone(), e.updated_at));
            }
            m.set_can_up(idx > 0);
            m.set_can_down(idx + 1 < list.len());
            use chrono::TimeZone;
            let t = chrono::Local.timestamp_millis_opt(e.created_at).single().map(|d| d.format("%H:%M %d/%m/%Y").to_string()).unwrap_or_default();
            m.set_sel_info(s(format!("Chụp lúc {t} · {}×{}", e.width, e.height)));
            let mut targets = vec![s("Chuyển sang thẻ khác…")];
            let mut ids = Vec::new();
            for t in &nb.topics {
                for c in nb.cards_of(&t.id) {
                    if c.id != e.card_id {
                        targets.push(s(format!("{} › {}", t.name, c.title)));
                        ids.push(c.id.clone());
                    }
                }
            }
            a.move_ids = ids;
            m.set_move_targets(ModelRc::new(VecModel::from(targets)));
        }
        a.dirty = false;
    });
}

// ---------------- Chụp màn hình ----------------

pub fn start_capture(region: bool, extra_ms: u64) {
    let nb = repo::snapshot();
    let check = app(|a| {
        if a.capture_busy || a.editor.is_some() || a.region.is_some() {
            return Err(None);
        }
        let Some(card) = target_card(a, &nb) else {
            return Err(Some("Chọn một thẻ con ở cột bên trái trước khi chụp".to_string()));
        };
        if !can_add(&nb.entries_of(&card), 0) {
            return Err(Some("Thẻ con đã đủ 100 trang – tạo thẻ con mới".to_string()));
        }
        a.capture_busy = true;
        let was = a.main.as_ref().map(|m| m.window().is_visible()).unwrap_or(false);
        if let Some(m) = &a.main {
            let _ = m.hide();
        }
        Ok((card, was, a.prefs.capture_delay_ms))
    });
    let (card, was_visible, delay) = match check {
        Ok(x) => x,
        Err(Some(msg)) => {
            show_main();
            banner(&msg, true);
            return;
        }
        Err(None) => return,
    };
    slint::Timer::single_shot(Duration::from_millis(delay + extra_ms), move || {
        let shot = platform::capture_primary();
        let Some(shot) = shot else {
            app(|a| a.capture_busy = false);
            show_main();
            banner("Không chụp được màn hình", true);
            return;
        };
        if region {
            open_region(shot, card, was_visible);
        } else {
            app(|a| a.capture_busy = false);
            editor::open(editor::Request::new_image(card, shot, true));
        }
    });
}

fn open_region(shot: image::RgbaImage, card: String, was_visible: bool) {
    let w = RegionWindow::new().expect("region window");
    w.set_shot(to_image(&shot));
    w.on_down(|x, y| {
        app(|a| {
            if let Some(r) = &mut a.region {
                r.start = Some((x, y));
                r.win.set_has_sel(false);
            }
        })
    });
    w.on_drag(|x, y| {
        app(|a| {
            if let Some(r) = &mut a.region {
                if let Some((sx, sy)) = r.start {
                    r.win.set_sel_x(sx.min(x));
                    r.win.set_sel_y(sy.min(y));
                    r.win.set_sel_w((x - sx).abs());
                    r.win.set_sel_h((y - sy).abs());
                    r.win.set_has_sel(true);
                    let sc = r.win.window().scale_factor();
                    r.win.set_size_text(s(format!("{} × {}", ((x - sx).abs() * sc) as u32, ((y - sy).abs() * sc) as u32)));
                }
            }
        })
    });
    w.on_up(|x, y| {
        let res = app(|a| {
            let r = a.region.as_mut()?;
            let (sx, sy) = r.start.take()?;
            let sc = r.win.window().scale_factor();
            let (sw, sh) = (r.shot.width(), r.shot.height());
            let px = ((sx.min(x)) * sc).max(0.0) as u32;
            let py = ((sy.min(y)) * sc).max(0.0) as u32;
            let pw = (((x - sx).abs()) * sc) as u32;
            let ph = (((y - sy).abs()) * sc) as u32;
            if pw < 8 || ph < 8 {
                r.win.set_has_sel(false);
                return None;
            }
            let px = px.min(sw.saturating_sub(1));
            let py = py.min(sh.saturating_sub(1));
            let pw = pw.min(sw - px);
            let ph = ph.min(sh - py);
            let crop = image::imageops::crop_imm(&r.shot, px, py, pw, ph).to_image();
            Some((crop, r.card_id.clone()))
        });
        if let Some((crop, card)) = res {
            close_region();
            editor::open(editor::Request::new_image(card, crop, true));
        }
    });
    w.on_cancel(|| {
        let was = app(|a| a.region.as_ref().map(|r| r.was_visible).unwrap_or(false));
        close_region();
        if was {
            show_main();
        }
    });
    w.window().set_fullscreen(true);
    let _ = w.show();
    app(|a| a.region = Some(RegionState { win: w, shot, card_id: card, start: None, was_visible }));
}

fn close_region() {
    let r = app(|a| {
        a.capture_busy = false;
        a.region.take()
    });
    if let Some(r) = r {
        let _ = r.win.hide();
        slint::Timer::single_shot(Duration::from_millis(10), move || drop(r));
    }
}

fn paste_clipboard() {
    let nb = repo::snapshot();
    let card = app(|a| target_card(a, &nb));
    let Some(card) = card else {
        banner("Chọn một thẻ con trước", true);
        return;
    };
    let img = arboard::Clipboard::new().ok().and_then(|mut c| c.get_image().ok()).and_then(|d| {
        image::RgbaImage::from_raw(d.width as u32, d.height as u32, d.bytes.into_owned())
    });
    match img {
        Some(mut img) => {
            for p in img.pixels_mut() {
                p.0[3] = 255;
            }
            editor::open(editor::Request::new_image(card, img, false))
        }
        None => banner("Clipboard không có ảnh", true),
    }
}

pub fn copy_to_clipboard(img: &image::RgbaImage) {
    if let Ok(mut c) = arboard::Clipboard::new() {
        let _ = c.set_image(arboard::ImageData {
            width: img.width() as usize,
            height: img.height() as usize,
            bytes: std::borrow::Cow::Borrowed(img.as_raw()),
        });
    }
}

// ---------------- Cài đặt ----------------

fn ps_warning(on: bool) -> String {
    if on && platform::printscreen_snipping_enabled() {
        "Windows đang dùng phím PrintScreen để mở Snipping Tool. Vào Cài đặt Windows → Trợ năng → Bàn phím, tắt \"Dùng phím Print screen để mở chụp màn hình\".".into()
    } else {
        String::new()
    }
}

pub fn open_settings() {
    let exists = app(|a| a.settings.is_some());
    if !exists {
        let w = SettingsWindow::new().expect("settings");
        w.on_sign_in(start_sign_in);
        w.on_cancel_sign_in(|| {
            net::cancel_sign_in();
        });
        w.on_sync_now(|| sync::request(0));
        w.on_sign_out(sign_out);
        w.on_prefs_changed(|| {
            app(|a| {
                let Some(w) = a.settings.as_ref().map(|w| w.clone_strong()) else { return };
                let ps_changed = a.prefs.printscreen != w.get_printscreen();
                a.prefs.auto_sync = w.get_auto_sync();
                a.prefs.autostart = w.get_autostart();
                a.prefs.auto_copy = w.get_auto_copy();
                a.prefs.printscreen = w.get_printscreen();
                a.prefs.capture_delay_ms = w.get_delay().round() as u64;
                a.prefs.save();
                sync::set_auto(a.prefs.auto_sync);
                platform::set_autostart(a.prefs.autostart);
                w.set_ps_warning(s(ps_warning(a.prefs.printscreen)));
                if ps_changed {
                    apply_hotkeys(a);
                    w.set_hotkey_error(s(&a.hotkey_error));
                }
            })
        });
        w.on_apply_hotkeys(|| {
            app(|a| {
                let Some(w) = a.settings.as_ref().map(|w| w.clone_strong()) else { return };
                let keys = prefs::all_keys();
                let mk = |c: bool, al: bool, sh: bool, wi: bool, k: i32| prefs::HotkeySpec {
                    mods: (if c { prefs::MOD_CONTROL } else { 0 })
                        | (if al { prefs::MOD_ALT } else { 0 })
                        | (if sh { prefs::MOD_SHIFT } else { 0 })
                        | (if wi { prefs::MOD_WIN } else { 0 }),
                    key: keys.get(k.max(0) as usize).cloned().unwrap_or_else(|| "S".into()),
                };
                let r = mk(w.get_r_ctrl(), w.get_r_alt(), w.get_r_shift(), w.get_r_win(), w.get_r_key());
                let f = mk(w.get_f_ctrl(), w.get_f_alt(), w.get_f_shift(), w.get_f_win(), w.get_f_key());
                if r.mods == 0 || f.mods == 0 {
                    w.set_hotkey_error(s("Mỗi phím tắt cần ít nhất một phím Ctrl / Alt / Shift / Win."));
                    return;
                }
                if r == f {
                    w.set_hotkey_error(s("Hai phím tắt đang trùng nhau."));
                    return;
                }
                a.prefs.hotkey_region = r;
                a.prefs.hotkey_full = f;
                a.prefs.save();
                apply_hotkeys(a);
                w.set_hotkey_error(s(if a.hotkey_error.is_empty() { "Đã áp dụng.".to_string() } else { a.hotkey_error.clone() }));
                a.dirty = true;
            })
        });
        w.on_reset_hotkeys(|| {
            app(|a| {
                if let Some(w) = &a.settings {
                    fill_hotkeys(w, &prefs::def_region(), &prefs::def_full());
                }
            })
        });
        w.on_open_data_dir(|| {
            let _ = open::that(prefs::base_dir());
        });
        app(|a| {
            w.set_win_icon(a.icon.clone());
            let keys: Vec<SharedString> = prefs::all_keys().into_iter().map(SharedString::from).collect();
            w.set_keys(ModelRc::new(VecModel::from(keys)));
            fill_hotkeys(&w, &a.prefs.hotkey_region, &a.prefs.hotkey_full);
            w.set_auto_sync(a.prefs.auto_sync);
            w.set_autostart(a.prefs.autostart);
            w.set_auto_copy(a.prefs.auto_copy);
            w.set_printscreen(a.prefs.printscreen);
            w.set_ps_warning(s(ps_warning(a.prefs.printscreen)));
            w.set_delay(a.prefs.capture_delay_ms as f32);
            w.set_hotkey_error(s(&a.hotkey_error));
            w.set_version(s(VERSION));
            w.set_data_dir(s(prefs::base_dir().display().to_string()));
            a.settings = Some(w);
        });
    }
    update_settings();
    app(|a| {
        if let Some(w) = &a.settings {
            let _ = w.show();
        }
    });
}

fn fill_hotkeys(w: &SettingsWindow, r: &prefs::HotkeySpec, f: &prefs::HotkeySpec) {
    let keys = prefs::all_keys();
    w.set_r_ctrl(r.mods & prefs::MOD_CONTROL != 0);
    w.set_r_alt(r.mods & prefs::MOD_ALT != 0);
    w.set_r_shift(r.mods & prefs::MOD_SHIFT != 0);
    w.set_r_win(r.mods & prefs::MOD_WIN != 0);
    w.set_r_key(keys.iter().position(|k| *k == r.key).unwrap_or(0) as i32);
    w.set_f_ctrl(f.mods & prefs::MOD_CONTROL != 0);
    w.set_f_alt(f.mods & prefs::MOD_ALT != 0);
    w.set_f_shift(f.mods & prefs::MOD_SHIFT != 0);
    w.set_f_win(f.mods & prefs::MOD_WIN != 0);
    w.set_f_key(keys.iter().position(|k| *k == f.key).unwrap_or(0) as i32);
}

fn update_settings() {
    app(|a| {
        let Some(w) = &a.settings else { return };
        let st = sync::status();
        w.set_signed_in(a.prefs.account_email.is_some());
        w.set_signing_in(a.signing_in);
        w.set_account_email(s(a.prefs.account_email.clone().unwrap_or_default()));
        w.set_account_name(s(a.prefs.account_name.clone().or(a.prefs.account_email.clone()).unwrap_or_default()));
        let (t, e) = sync_text(a);
        w.set_sync_text(s(t));
        w.set_sync_error(e);
        w.set_needs_sign_in(st.needs_sign_in);
    });
}

fn apply_hotkeys(a: &mut App) {
    if let Some(h) = &mut a.hotkeys {
        let fails = h.apply(&a.prefs.hotkey_region, &a.prefs.hotkey_full, a.prefs.printscreen);
        a.hotkey_error = if fails.is_empty() {
            String::new()
        } else {
            format!("Không đăng ký được {} – phần mềm khác đang dùng. Đổi phím trong Cài đặt.", fails.join(", "))
        };
    }
}

// ---------------- Tài khoản ----------------

fn start_sign_in() {
    let busy = app(|a| {
        if a.signing_in {
            return true;
        }
        a.signing_in = true;
        false
    });
    if busy {
        return;
    }
    update_settings();
    std::thread::spawn(|| {
        let r = net::sign_in();
        let _ = slint::invoke_from_event_loop(move || {
            app(|a| a.signing_in = false);
            match r {
                Ok((refresh, user)) => {
                    let owner = repo::owner();
                    if owner.as_deref() == Some(user.email.as_str()) || repo::snapshot().is_empty() {
                        finish_sign_in(user, refresh, false);
                    } else {
                        show_conflict(user, refresh, owner);
                    }
                }
                Err(e) => banner(&format!("Đăng nhập chưa xong: {e}"), true),
            }
            update_settings();
        });
    });
}

fn show_conflict(user: net::UserInfo, refresh: String, owner: Option<String>) {
    let w = ConflictWindow::new().expect("conflict");
    w.set_email(s(&user.email));
    w.set_owner_text(s(match &owner {
        None => "Trên máy đang có dữ liệu chưa đồng bộ với tài khoản nào.".to_string(),
        Some(o) => format!("Dữ liệu trên máy đang thuộc tài khoản {o}."),
    }));
    fn resolve(separate: Option<bool>) {
        let c = app(|a| a.conflict.take());
        if let Some((w, user, refresh)) = c {
            let _ = w.hide();
            match separate {
                Some(sep) => finish_sign_in(user, refresh, sep),
                None => {
                    net::forget_token();
                    banner("Đã huỷ đăng nhập", false);
                }
            }
            slint::Timer::single_shot(Duration::from_millis(10), move || drop(w));
        }
        update_settings();
    }
    w.on_merge(|| resolve(Some(false)));
    w.on_separate(|| resolve(Some(true)));
    w.on_cancel(|| resolve(None));
    app(|a| w.set_win_icon(a.icon.clone()));
    let _ = w.show();
    app(|a| a.conflict = Some((w, user, refresh)));
}

fn finish_sign_in(user: net::UserInfo, refresh: String, separate: bool) {
    if separate {
        repo::switch_store(&user.email);
    } else {
        repo::set_owner(Some(&user.email));
    }
    app(|a| {
        if separate {
            a.selected_card = None;
            a.selected_entry = None;
        }
        a.prefs.account_email = Some(user.email.clone());
        a.prefs.account_name = user.name.clone();
        a.prefs.account_photo = user.picture.clone();
        a.prefs.set_refresh_token(Some(&refresh));
        a.prefs.save();
        a.dirty = true;
    });
    sync::set_account(Some((user.email.clone(), Some(refresh))));
    sync::request(0);
    banner(&format!("Đã đăng nhập {}", user.email), false);
}

fn sign_out() {
    app(|a| {
        a.prefs.clear_account();
        a.dirty = true;
    });
    net::forget_token();
    sync::set_account(None);
    banner("Đã đăng xuất – dữ liệu vẫn giữ trên máy", false);
    update_settings();
}

// ---------------- Xuất PDF ----------------

fn ordered_cards(nb: &Notebook, sel: &HashSet<String>) -> Vec<NoteCard> {
    nb.topics.iter().flat_map(|t| nb.cards_of(&t.id)).filter(|c| sel.contains(&c.id)).cloned().collect()
}

fn export_opts(w: &ExportWindow) -> pdf::Options {
    pdf::Options { cover: w.get_cover(), stamps: w.get_stamps(), max_dim: [900, 1400, 2400][w.get_quality().clamp(0, 2) as usize] }
}

fn refresh_export() {
    let nb = repo::snapshot();
    app(|a| {
        let Some(x) = &mut a.export else { return };
        let mut rows = Vec::new();
        let mut map = Vec::new();
        for t in &nb.topics {
            let cards = nb.cards_of(&t.id);
            let n = cards.iter().filter(|c| x.sel.contains(&c.id)).count();
            rows.push(ExportRow { kind: 0, id: s(&t.id), title: s(&t.name), info: s(format!("{n}/{} thẻ", cards.len())), checked: n > 0 && n == cards.len() });
            map.push((0, t.id.clone()));
            for c in cards {
                rows.push(ExportRow { kind: 1, id: s(&c.id), title: s(&c.title), info: s(format!("{} trang", nb.pages_of(&c.id))), checked: x.sel.contains(&c.id) });
                map.push((1, c.id.clone()));
            }
        }
        x.map = map;
        x.win.set_rows(ModelRc::new(VecModel::from(rows)));
        let cards = ordered_cards(&nb, &x.sel);
        let est = pdf::estimate(&nb, &cards, &export_opts(&x.win));
        x.win.set_summary(s(if cards.is_empty() { "Chưa chọn thẻ nào".to_string() } else { format!("{} thẻ · {} trang A4", cards.len(), est) }));
    });
}

fn open_export(pre: Vec<String>) {
    let exists = app(|a| a.export.is_some());
    if !exists {
        let w = ExportWindow::new().expect("export");
        w.on_toggle(|i| {
            let nb = repo::snapshot();
            app(|a| {
                let Some(x) = &mut a.export else { return };
                let Some((kind, id)) = x.map.get(i as usize).cloned() else { return };
                if kind == 0 {
                    let ids: Vec<String> = nb.cards_of(&id).iter().map(|c| c.id.clone()).collect();
                    let all = ids.iter().all(|c| x.sel.contains(c));
                    for c in ids {
                        if all {
                            x.sel.remove(&c);
                        } else {
                            x.sel.insert(c);
                        }
                    }
                } else if !x.sel.remove(&id) {
                    x.sel.insert(id);
                }
            });
            refresh_export();
        });
        w.on_select_all(|| {
            let nb = repo::snapshot();
            app(|a| {
                if let Some(x) = &mut a.export {
                    if x.sel.len() == nb.cards.len() {
                        x.sel.clear();
                    } else {
                        x.sel = nb.cards.iter().map(|c| c.id.clone()).collect();
                    }
                }
            });
            refresh_export();
        });
        w.on_options_changed(refresh_export);
        w.on_close_clicked(|| {
            app(|a| {
                if let Some(x) = &a.export {
                    let _ = x.win.hide();
                }
            })
        });
        w.on_export(|| {
            let nb = repo::snapshot();
            app(|a| {
                let Some(x) = &mut a.export else { return };
                let cards = ordered_cards(&nb, &x.sel);
                if cards.is_empty() {
                    return;
                }
                let opts = export_opts(&x.win);
                let docs = std::env::var("USERPROFILE").map(std::path::PathBuf::from).unwrap_or_else(|_| prefs::base_dir()).join("Documents").join("TNL SnapNote");
                let _ = std::fs::create_dir_all(&docs);
                let out = docs.join(format!("TNL_SnapNote_{}.pdf", chrono::Local::now().format("%Y%m%d_%H%M%S")));
                let job = Arc::new(Mutex::new((0usize, 1usize, None)));
                x.job = Some(job.clone());
                x.win.set_busy(true);
                x.win.set_result(s(""));
                std::thread::spawn(move || {
                    let jp = job.clone();
                    let r = pdf::export(&nb, &cards, opts, &out, &move |d, t| {
                        let mut g = jp.lock().unwrap();
                        g.0 = d;
                        g.1 = t.max(1);
                    });
                    job.lock().unwrap().2 = Some(r.map(|_| out));
                });
            });
        });
        app(|a| {
            w.set_win_icon(a.icon.clone());
            a.export = Some(ExportState { win: w, sel: HashSet::new(), map: Vec::new(), job: None });
        });
    }
    app(|a| {
        if let Some(x) = &mut a.export {
            if !pre.is_empty() {
                x.sel = pre.into_iter().collect();
            }
        }
    });
    refresh_export();
    app(|a| {
        if let Some(x) = &a.export {
            let _ = x.win.show();
        }
    });
}

fn poll_export() {
    app(|a| {
        let Some(x) = &mut a.export else { return };
        let Some(job) = x.job.clone() else { return };
        let (d, t, res) = {
            let mut g = job.lock().unwrap();
            (g.0, g.1, g.2.take())
        };
        x.win.set_progress(d as f32 / t as f32);
        if let Some(r) = res {
            x.job = None;
            x.win.set_busy(false);
            match r {
                Ok(p) => {
                    x.win.set_result(s(format!("Đã lưu: {}", p.display())));
                    let _ = open::that(&p);
                }
                Err(e) => x.win.set_result(s(format!("Xuất PDF lỗi: {e}"))),
            }
        }
    });
}

// ---------------- Vòng lặp ----------------

fn handle_action(act: Action) {
    match act {
        Action::CaptureRegion => start_capture(true, 0),
        Action::CaptureFull => start_capture(false, 0),
        Action::CaptureRegionDelayed => start_capture(true, 3000),
        Action::ShowMain => show_main(),
        Action::SyncNow => sync::request(0),
        Action::Settings => open_settings(),
        Action::Quit => {
            app(|a| a.prefs.save());
            slint::quit_event_loop().ok();
        }
    }
}

fn tick() {
    // phím tắt + khay hệ thống
    let act = app(|a| a.hotkeys.as_ref().and_then(|h| h.poll()).or_else(|| a.tray.as_ref().and_then(|t| t.poll())));
    if let Some(act) = act {
        handle_action(act);
    }
    // ảnh thu nhỏ xong
    app(|a| {
        while let Ok(r) = a.thumb_rx.try_recv() {
            a.thumb_pending.remove(&r.key);
            let img = Image::from_rgba8_premultiplied(SharedPixelBuffer::<Rgba8Pixel>::clone_from_slice(&r.data, r.w, r.h));
            a.thumbs.insert(r.key, img);
            a.dirty = true;
        }
        let rev = repo::REVISION.load(std::sync::atomic::Ordering::SeqCst);
        if rev != a.last_rev {
            a.last_rev = rev;
            a.dirty = true;
        }
        let st = sync::status();
        let msg = format!("{}{:?}{}{}", st.running, st.message, st.error, st.last_at);
        if msg != a.last_sync_msg {
            a.last_sync_msg = msg;
            a.dirty = true;
            if st.last_at > a.prefs.last_sync_at {
                a.prefs.last_sync_at = st.last_at;
                a.prefs.save();
            }
        }
        if let Some((_, _, t)) = &a.banner {
            if t.elapsed() > Duration::from_secs(7) {
                a.banner = None;
                a.dirty = true;
            }
        }
    });
    let dirty = app(|a| a.dirty);
    if dirty {
        refresh_main();
        update_settings();
    }
    editor::tick();
    poll_export();
}

fn start_thumb_worker() -> (Sender<ThumbReq>, Receiver<ThumbResp>) {
    let (tx, rx) = channel::<ThumbReq>();
    let (rtx, rrx) = channel::<ThumbResp>();
    std::thread::spawn(move || {
        while let Ok(req) = rx.recv() {
            let img = render::render_file(&req.path, &req.anns, req.max).unwrap_or_else(|| image::RgbaImage::from_pixel(4, 4, image::Rgba([238, 236, 231, 255])));
            let _ = rtx.send(ThumbResp { key: req.key, w: img.width(), h: img.height(), data: img.into_raw() });
        }
    });
    (tx, rrx)
}

/// Chỉ chạy một bản: mở lần hai thì bản đang chạy hiện cửa sổ.
fn single_instance() -> Option<std::fs::File> {
    use std::io::{Read, Write};
    let base = prefs::base_dir();
    let lock = std::fs::OpenOptions::new().create(true).write(true).truncate(false).open(base.join("app.lock")).ok()?;
    let port_file = base.join("app.port");
    if lock.try_lock().is_err() {
        if let Ok(p) = std::fs::read_to_string(&port_file) {
            if let Ok(mut s) = std::net::TcpStream::connect(format!("127.0.0.1:{}", p.trim())) {
                let _ = s.write_all(b"show\n");
            }
        }
        return None;
    }
    if let Ok(l) = std::net::TcpListener::bind("127.0.0.1:0") {
        if let Ok(addr) = l.local_addr() {
            let _ = std::fs::write(&port_file, addr.port().to_string());
        }
        std::thread::spawn(move || {
            for mut st in l.incoming().flatten() {
                let mut buf = [0u8; 8];
                let n = st.read(&mut buf).unwrap_or(0);
                if buf[..n].starts_with(b"show") {
                    let _ = slint::invoke_from_event_loop(show_main);
                }
            }
        });
    }
    Some(lock)
}

fn main() {
    let Some(_lock) = single_instance() else { return };
    let base = prefs::base_dir();
    repo::init(&base.join("data"));
    repo::set_on_changed(Box::new(sync::on_local_change));
    let p = Prefs::load();
    sync::set_auto(p.auto_sync);
    if let Some(email) = &p.account_email {
        sync::set_account(Some((email.clone(), p.refresh_token())));
    }
    platform::set_autostart(p.autostart);
    let (rgba, iw, ih) = platform::app_icon_rgba();
    let icon = Image::from_rgba8_premultiplied(SharedPixelBuffer::<Rgba8Pixel>::clone_from_slice(&rgba, iw, ih));
    let (thumb_tx, thumb_rx) = start_thumb_worker();
    let tray = platform::Tray::new(rgba, iw, ih, &p.hotkey_region.label(), &p.hotkey_full.label());
    let last_sync = p.last_sync_at;
    APP.with(|a| {
        *a.borrow_mut() = Some(App {
            prefs: p,
            icon,
            main: None,
            editor: None,
            region: None,
            settings: None,
            export: None,
            conflict: None,
            selected_card: None,
            selected_entry: None,
            collapsed: HashSet::new(),
            tree_map: Vec::new(),
            move_ids: Vec::new(),
            desc_loaded: None,
            last_rev: 0,
            last_sync_msg: String::new(),
            thumbs: HashMap::new(),
            thumb_pending: HashSet::new(),
            thumb_tx,
            thumb_rx,
            capture_busy: false,
            hotkeys: platform::Hotkeys::new(),
            tray,
            hotkey_error: String::new(),
            banner: None,
            signing_in: false,
            prompt: None,
            confirm: None,
            dirty: true,
        })
    });
    app(|a| {
        a.selected_card = a.prefs.last_card_id.clone();
        apply_hotkeys(a);
    });
    sync::start(last_sync);

    let start_hidden = std::env::args().any(|x| x == "--tray");
    if !start_hidden {
        show_main();
    }
    let timer = slint::Timer::default();
    timer.start(slint::TimerMode::Repeated, Duration::from_millis(80), tick);
    let _ = Rc::new(());
    slint::run_event_loop_until_quit().ok();
}

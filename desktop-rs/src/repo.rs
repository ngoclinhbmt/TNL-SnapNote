//! Kho dữ liệu trên máy: <base>/notebook (notebook.json + images/ + owner.txt),
//! kho của tài khoản khác "để riêng" ở <base>/parked/<email>.

use crate::model::*;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Mutex, OnceLock};

pub struct Repo {
    base: PathBuf,
    pub nb: Notebook,
    pub owner: Option<String>,
}

static REPO: OnceLock<Mutex<Repo>> = OnceLock::new();
/// Tăng mỗi lần dữ liệu đổi – giao diện so sánh để biết khi nào vẽ lại.
pub static REVISION: AtomicU64 = AtomicU64::new(1);
static ON_CHANGED: OnceLock<Box<dyn Fn() + Send + Sync>> = OnceLock::new();

const COLORS: [u32; 6] = [0xFF0F5C63, 0xFF3D4B5C, 0xFF6B5A2E, 0xFF7A3E8E, 0xFF2F6B3A, 0xFF9C3D2E];

pub fn init(base: &Path) {
    let mut r = Repo { base: base.to_path_buf(), nb: Notebook::default(), owner: None };
    r.load();
    let _ = REPO.set(Mutex::new(r));
}

pub fn set_on_changed(f: Box<dyn Fn() + Send + Sync>) {
    let _ = ON_CHANGED.set(f);
}

pub fn with<R>(f: impl FnOnce(&Repo) -> R) -> R {
    let g = REPO.get().expect("repo").lock().unwrap();
    f(&g)
}

/// Thay đổi do người dùng: lưu file, tăng revision, hẹn đồng bộ.
pub fn mutate<R>(f: impl FnOnce(&mut Notebook) -> R) -> R {
    let r = {
        let mut g = REPO.get().expect("repo").lock().unwrap();
        let r = f(&mut g.nb);
        g.save();
        r
    };
    REVISION.fetch_add(1, Ordering::SeqCst);
    if let Some(cb) = ON_CHANGED.get() {
        cb();
    }
    r
}

pub fn snapshot() -> Notebook {
    with(|r| r.nb.clone())
}

pub fn owner() -> Option<String> {
    with(|r| r.owner.clone())
}

pub fn images_dir() -> PathBuf {
    with(|r| r.images_dir())
}

pub fn image_file(name: &str) -> PathBuf {
    images_dir().join(name)
}

pub fn set_owner(email: Option<&str>) {
    let mut g = REPO.get().expect("repo").lock().unwrap();
    let f = g.root().join("owner.txt");
    match email {
        Some(e) => {
            let _ = fs::write(&f, e);
        }
        None => {
            let _ = fs::remove_file(&f);
        }
    }
    g.owner = email.map(|s| s.to_string());
}

/// Để riêng dữ liệu đang có, mở kho của `email` (lấy lại kho cũ nếu có).
pub fn switch_store(email: &str) {
    {
        let mut g = REPO.get().expect("repo").lock().unwrap();
        let parked = g.base.join("parked");
        let _ = fs::create_dir_all(&parked);
        let old_key = park_key(g.owner.as_deref());
        let dest = parked.join(&old_key);
        if dest.exists() {
            let _ = fs::remove_dir_all(&dest);
        }
        let _ = fs::rename(g.root(), &dest);
        let mine = parked.join(park_key(Some(email)));
        let target = g.base.join("notebook");
        if mine.exists() {
            let _ = fs::rename(&mine, &target);
        } else {
            let _ = fs::create_dir_all(&target);
        }
        g.load();
    }
    set_owner(Some(email));
    REVISION.fetch_add(1, Ordering::SeqCst);
}

fn park_key(email: Option<&str>) -> String {
    email
        .unwrap_or("local")
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() || "@._-".contains(c) { c } else { '_' })
        .collect()
}

/// Ghi kết quả đồng bộ (gộp thêm với dữ liệu hiện tại để không mất thay đổi vừa làm).
pub fn apply_merged(merged: &Notebook) {
    {
        let mut g = REPO.get().expect("repo").lock().unwrap();
        g.nb = merge(&g.nb, merged);
        g.save();
    }
    REVISION.fetch_add(1, Ordering::SeqCst);
}

impl Repo {
    fn root(&self) -> PathBuf {
        let p = self.base.join("notebook");
        let _ = fs::create_dir_all(&p);
        p
    }
    pub fn images_dir(&self) -> PathBuf {
        let p = self.root().join("images");
        let _ = fs::create_dir_all(&p);
        p
    }
    fn load(&mut self) {
        let f = self.root().join("notebook.json");
        self.nb = fs::read_to_string(&f).ok().and_then(|s| Notebook::from_json(&s)).unwrap_or_default();
        self.owner = fs::read_to_string(self.root().join("owner.txt"))
            .ok()
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());
    }
    fn save(&self) {
        let root = self.root();
        let tmp = root.join("notebook.json.tmp");
        if fs::write(&tmp, self.nb.to_json()).is_ok() {
            let dst = root.join("notebook.json");
            if fs::rename(&tmp, &dst).is_err() {
                let _ = fs::remove_file(&dst);
                let _ = fs::rename(&tmp, &dst);
            }
        }
    }
}

fn new_id() -> String {
    uuid::Uuid::new_v4().to_string()
}

// ---------------- Thao tác ----------------

pub fn add_topic(name: &str) -> String {
    let id = new_id();
    let idc = id.clone();
    mutate(|nb| {
        let color = COLORS[nb.topics.len() % COLORS.len()] as i32 as i64;
        let t = now_ms();
        nb.topics.push(Topic { id: idc, name: name.trim().to_string(), color, created_at: t, updated_at: t });
    });
    id
}

pub fn rename_topic(id: &str, name: &str) {
    mutate(|nb| {
        if let Some(t) = nb.topics.iter_mut().find(|t| t.id == id) {
            t.name = name.trim().to_string();
            t.updated_at = now_ms();
        }
    });
}

pub fn delete_topic(id: &str) {
    let cards: Vec<String> = with(|r| r.nb.cards_of(id).iter().map(|c| c.id.clone()).collect());
    for c in cards {
        delete_card(&c);
    }
    mutate(|nb| {
        nb.topics.retain(|t| t.id != id);
        nb.deleted.insert(id.to_string(), now_ms());
    });
}

pub fn add_card(topic_id: &str, title: &str) -> String {
    let id = new_id();
    let idc = id.clone();
    mutate(|nb| {
        let t = now_ms();
        nb.cards.push(NoteCard { id: idc, topic_id: topic_id.to_string(), title: title.trim().to_string(), created_at: t, updated_at: t });
    });
    id
}

pub fn rename_card(id: &str, title: &str) {
    mutate(|nb| {
        if let Some(c) = nb.cards.iter_mut().find(|c| c.id == id) {
            c.title = title.trim().to_string();
            c.updated_at = now_ms();
        }
    });
}

pub fn delete_card(id: &str) {
    let dir = images_dir();
    mutate(|nb| {
        let t = now_ms();
        let ids: Vec<(String, String)> =
            nb.entries.iter().filter(|e| e.card_id == id).map(|e| (e.id.clone(), e.image_file.clone())).collect();
        for (eid, img) in &ids {
            let _ = fs::remove_file(dir.join(img));
            nb.deleted.insert(eid.clone(), t);
        }
        nb.entries.retain(|e| e.card_id != id);
        nb.cards.retain(|c| c.id != id);
        nb.deleted.insert(id.to_string(), t);
    });
}

pub fn add_entry(card_id: &str, image: &str, w: u32, h: u32, desc: &str, anns: Vec<Annotation>, created_at: i64) -> String {
    let id = new_id();
    let idc = id.clone();
    mutate(|nb| {
        let max_order = nb.entries.iter().filter(|e| e.card_id == card_id).map(|e| e.order).fold(0.0, f64::max);
        nb.entries.push(Entry {
            id: idc,
            card_id: card_id.to_string(),
            image_file: image.to_string(),
            width: w as i64,
            height: h as i64,
            description: desc.to_string(),
            created_at,
            order: max_order + 1.0,
            annotations: anns,
            updated_at: now_ms(),
        });
    });
    id
}

pub fn update_entry(id: &str, desc: &str, anns: Vec<Annotation>) {
    mutate(|nb| {
        if let Some(e) = nb.entries.iter_mut().find(|e| e.id == id) {
            e.description = desc.to_string();
            e.annotations = anns;
            e.updated_at = now_ms();
        }
    });
}

pub fn delete_entry(id: &str) {
    let dir = images_dir();
    mutate(|nb| {
        if let Some(e) = nb.entries.iter().find(|e| e.id == id) {
            let _ = fs::remove_file(dir.join(&e.image_file));
        }
        nb.entries.retain(|e| e.id != id);
        nb.deleted.insert(id.to_string(), now_ms());
    });
}

pub fn move_entry(id: &str, dir: i32) {
    mutate(|nb| {
        let Some(e) = nb.entries.iter().find(|e| e.id == id).cloned() else { return };
        let list: Vec<(String, f64)> = nb.entries_of(&e.card_id).iter().map(|x| (x.id.clone(), x.order)).collect();
        let Some(i) = list.iter().position(|x| x.0 == id) else { return };
        let j = i as i32 + dir;
        if j < 0 || j as usize >= list.len() {
            return;
        }
        let (oid, oorder) = list[j as usize].clone();
        let t = now_ms();
        for x in nb.entries.iter_mut() {
            if x.id == e.id {
                x.order = oorder;
                x.updated_at = t;
            } else if x.id == oid {
                x.order = e.order;
                x.updated_at = t;
            }
        }
    });
}

pub fn move_entry_to_card(id: &str, card_id: &str) {
    mutate(|nb| {
        let max_order = nb.entries.iter().filter(|e| e.card_id == card_id).map(|e| e.order).fold(0.0, f64::max);
        if let Some(e) = nb.entries.iter_mut().find(|e| e.id == id) {
            e.card_id = card_id.to_string();
            e.order = max_order + 1.0;
            e.updated_at = now_ms();
        }
    });
}

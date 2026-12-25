//! Dữ liệu sổ tay – cùng định dạng notebook.json với bản Android (Kotlin).

use serde::{Deserialize, Serialize};
use std::collections::HashMap;

pub const MAX_PAGES: usize = 100;
pub const WARN_PAGES: usize = 90;
pub const LONG_DESC: usize = 600;
pub const NUMBER_RADIUS: f32 = 0.035;

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct Topic {
    pub id: String,
    pub name: String,
    #[serde(default = "default_topic_color")]
    pub color: i64,
    #[serde(default)]
    pub created_at: i64,
    #[serde(default)]
    pub updated_at: i64,
}

fn default_topic_color() -> i64 {
    0xFF0F5C63u32 as i32 as i64
}

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct NoteCard {
    pub id: String,
    pub topic_id: String,
    pub title: String,
    #[serde(default)]
    pub created_at: i64,
    #[serde(default)]
    pub updated_at: i64,
}

/// Loại nét: OVAL, RECT, ARROW, TEXT, PEN, NUMBER (để dạng chuỗi để bản cũ/mới đọc được nhau).
#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct Annotation {
    #[serde(rename = "type")]
    pub kind: String,
    pub color: i64,
    #[serde(default = "default_stroke")]
    pub stroke_w: f32,
    #[serde(default)]
    pub pts: Vec<f32>,
    #[serde(default)]
    pub text: String,
    #[serde(default = "default_text_size")]
    pub text_size: f32,
}

fn default_stroke() -> f32 {
    0.008
}
fn default_text_size() -> f32 {
    0.045
}

impl Annotation {
    pub fn argb(&self) -> u32 {
        self.color as u32
    }
}

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct Entry {
    pub id: String,
    pub card_id: String,
    pub image_file: String,
    #[serde(default)]
    pub width: i64,
    #[serde(default)]
    pub height: i64,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub created_at: i64,
    #[serde(default)]
    pub order: f64,
    #[serde(default)]
    pub annotations: Vec<Annotation>,
    #[serde(default)]
    pub updated_at: i64,
}

impl Entry {
    pub fn is_portrait(&self) -> bool {
        self.height >= self.width
    }
}

#[derive(Clone, Debug, Default, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct Notebook {
    #[serde(default = "one")]
    pub version: i64,
    #[serde(default)]
    pub topics: Vec<Topic>,
    #[serde(default)]
    pub cards: Vec<NoteCard>,
    #[serde(default)]
    pub entries: Vec<Entry>,
    #[serde(default)]
    pub deleted: HashMap<String, i64>,
}

fn one() -> i64 {
    1
}

impl Notebook {
    pub fn from_json(s: &str) -> Option<Notebook> {
        let mut nb: Notebook = serde_json::from_str(s).ok()?;
        // updatedAt thiếu (dữ liệu cũ) = createdAt
        for t in &mut nb.topics {
            if t.updated_at == 0 {
                t.updated_at = t.created_at;
            }
        }
        for c in &mut nb.cards {
            if c.updated_at == 0 {
                c.updated_at = c.created_at;
            }
        }
        for e in &mut nb.entries {
            if e.updated_at == 0 {
                e.updated_at = e.created_at;
            }
        }
        Some(nb)
    }

    pub fn to_json(&self) -> String {
        serde_json::to_string(self).unwrap_or_default()
    }

    pub fn is_empty(&self) -> bool {
        self.topics.is_empty() && self.cards.is_empty() && self.entries.is_empty()
    }

    pub fn cards_of(&self, topic_id: &str) -> Vec<&NoteCard> {
        let mut v: Vec<&NoteCard> = self.cards.iter().filter(|c| c.topic_id == topic_id).collect();
        v.sort_by_key(|c| c.created_at);
        v
    }

    pub fn entries_of(&self, card_id: &str) -> Vec<&Entry> {
        let mut v: Vec<&Entry> = self.entries.iter().filter(|e| e.card_id == card_id).collect();
        v.sort_by(|a, b| a.order.partial_cmp(&b.order).unwrap_or(std::cmp::Ordering::Equal));
        v
    }

    pub fn card(&self, id: &str) -> Option<&NoteCard> {
        self.cards.iter().find(|c| c.id == id)
    }
    pub fn topic(&self, id: &str) -> Option<&Topic> {
        self.topics.iter().find(|t| t.id == id)
    }
    pub fn entry(&self, id: &str) -> Option<&Entry> {
        self.entries.iter().find(|e| e.id == id)
    }

    pub fn pages_of(&self, card_id: &str) -> usize {
        page_count_iter(self.entries_of(card_id).iter().map(|e| desc_len(&e.description)))
    }
}

/// Độ dài mô tả tính như Kotlin (đơn vị UTF-16).
pub fn desc_len(s: &str) -> usize {
    s.encode_utf16().count()
}

pub fn is_full_page(e: &Entry) -> bool {
    desc_len(&e.description) > LONG_DESC
}

/// Dàn trang: mỗi trang 2 ô; mô tả > 600 ký tự chiếm cả trang. Trả về danh sách trang (chỉ số mục).
pub fn layout_lens(lens: &[usize]) -> Vec<Vec<usize>> {
    let mut pages = Vec::new();
    let mut cur: Vec<usize> = Vec::new();
    for (i, &l) in lens.iter().enumerate() {
        if l > LONG_DESC {
            if !cur.is_empty() {
                pages.push(std::mem::take(&mut cur));
            }
            pages.push(vec![i]);
        } else {
            cur.push(i);
            if cur.len() == 2 {
                pages.push(std::mem::take(&mut cur));
            }
        }
    }
    if !cur.is_empty() {
        pages.push(cur);
    }
    pages
}

pub fn page_count_iter<I: Iterator<Item = usize>>(lens: I) -> usize {
    let v: Vec<usize> = lens.collect();
    layout_lens(&v).len()
}

pub fn layout(entries: &[&Entry]) -> Vec<Vec<usize>> {
    let lens: Vec<usize> = entries.iter().map(|e| desc_len(&e.description)).collect();
    layout_lens(&lens)
}

/// Còn thêm được 1 mục (mô tả dài new_len) mà không vượt 100 trang không.
pub fn can_add(entries: &[&Entry], new_len: usize) -> bool {
    let mut lens: Vec<usize> = entries.iter().map(|e| desc_len(&e.description)).collect();
    lens.push(new_len.min(LONG_DESC + 1));
    layout_lens(&lens).len() <= MAX_PAGES
}

// ---------------- Gộp (đồng bộ) ----------------

pub fn merge(a: &Notebook, b: &Notebook) -> Notebook {
    let mut deleted: HashMap<String, i64> = HashMap::new();
    for (k, v) in a.deleted.iter().chain(b.deleted.iter()) {
        let e = deleted.entry(k.clone()).or_insert(0);
        if *v > *e {
            *e = *v;
        }
    }
    fn pick<T: Clone>(la: &[T], lb: &[T], id: impl Fn(&T) -> &str, upd: impl Fn(&T) -> i64, deleted: &HashMap<String, i64>) -> Vec<T> {
        let mut order: Vec<String> = Vec::new();
        let mut map: HashMap<String, T> = HashMap::new();
        for x in la.iter().chain(lb.iter()) {
            let k = id(x).to_string();
            match map.get(&k) {
                None => {
                    order.push(k.clone());
                    map.insert(k, x.clone());
                }
                Some(cur) => {
                    if upd(x) > upd(cur) {
                        map.insert(k, x.clone());
                    }
                }
            }
        }
        order
            .into_iter()
            .filter_map(|k| map.remove(&k))
            .filter(|x| deleted.get(id(x)).map_or(true, |d| *d < upd(x)))
            .collect()
    }
    let topics = pick(&a.topics, &b.topics, |t| &t.id, |t| t.updated_at, &deleted);
    let topic_ids: std::collections::HashSet<&str> = topics.iter().map(|t| t.id.as_str()).collect();
    let cards: Vec<NoteCard> = pick(&a.cards, &b.cards, |c| &c.id, |c| c.updated_at, &deleted)
        .into_iter()
        .filter(|c| topic_ids.contains(c.topic_id.as_str()))
        .collect();
    let card_ids: std::collections::HashSet<&str> = cards.iter().map(|c| c.id.as_str()).collect();
    let entries: Vec<Entry> = pick(&a.entries, &b.entries, |e| &e.id, |e| e.updated_at, &deleted)
        .into_iter()
        .filter(|e| card_ids.contains(e.card_id.as_str()))
        .collect();
    let cutoff = now_ms() - 180 * 24 * 3600 * 1000;
    deleted.retain(|_, v| *v > cutoff);
    Notebook { version: 1, topics, cards, entries, deleted }
}

pub fn now_ms() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

// ---------------- Thao tác trên nét ----------------

pub fn next_number(list: &[Annotation]) -> usize {
    list.iter().filter(|a| a.kind == "NUMBER").count() + 1
}

pub fn renumber(list: &mut [Annotation]) {
    let mut n = 0;
    for a in list.iter_mut() {
        if a.kind == "NUMBER" {
            n += 1;
            a.text = n.to_string();
        }
    }
}

pub fn move_ann(a: &mut Annotation, dx: f32, dy: f32) {
    if a.pts.len() < 2 {
        return;
    }
    let xs: Vec<f32> = a.pts.iter().step_by(2).copied().collect();
    let ys: Vec<f32> = a.pts.iter().skip(1).step_by(2).copied().collect();
    let minx = xs.iter().cloned().fold(f32::MAX, f32::min);
    let maxx = xs.iter().cloned().fold(f32::MIN, f32::max);
    let miny = ys.iter().cloned().fold(f32::MAX, f32::min);
    let maxy = ys.iter().cloned().fold(f32::MIN, f32::max);
    let dx = dx.clamp(-minx, 1.0 - maxx);
    let dy = dy.clamp(-miny, 1.0 - maxy);
    for (i, v) in a.pts.iter_mut().enumerate() {
        if i % 2 == 0 {
            *v += dx
        } else {
            *v += dy
        }
    }
}

pub fn restyle(a: &mut Annotation, color: Option<i64>, stroke: Option<f32>, stroke_index: Option<usize>) {
    if let Some(c) = color {
        a.color = c;
    }
    if let Some(s) = stroke {
        a.stroke_w = s;
    }
    if let Some(i) = stroke_index {
        if a.kind == "TEXT" {
            a.text_size = 0.04 + i as f32 * 0.008;
        }
        if a.kind == "NUMBER" {
            a.text_size = NUMBER_RADIUS * (0.75 + i as f32 * 0.25);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_kotlin_json() {
        let s = r#"{"version":1,"topics":[{"id":"t","name":"FlyCamPath","color":-15770525,"createdAt":5}],
        "cards":[{"id":"c","topicId":"t","title":"Tab Plan","createdAt":6,"updatedAt":7}],
        "entries":[{"id":"e","cardId":"c","imageFile":"a.jpg","width":1080,"height":2340,"description":"x","createdAt":8,"order":1.0,
        "annotations":[{"type":"NUMBER","color":-2544352,"strokeW":0.008,"pts":[0.5,0.5],"text":"1","textSize":0.035}]}],
        "deleted":{"z":9}}"#;
        let nb = Notebook::from_json(s).unwrap();
        assert_eq!(nb.topics[0].updated_at, 5);
        assert_eq!(nb.entries[0].updated_at, 8);
        assert_eq!(nb.entries[0].annotations[0].argb(), 0xFFD92D20);
        let back = Notebook::from_json(&nb.to_json()).unwrap();
        assert_eq!(back, nb);
    }

    #[test]
    fn pagination() {
        assert_eq!(layout_lens(&[1, 1, 1]).len(), 2);
        assert_eq!(layout_lens(&[1, 700, 1]).len(), 3);
    }

    #[test]
    fn merge_tombstone() {
        let mut a = Notebook::default();
        a.topics.push(Topic { id: "t".into(), name: "A".into(), color: 0, created_at: 1, updated_at: 1 });
        let mut b = Notebook::default();
        b.deleted.insert("t".into(), now_ms());
        assert!(merge(&a, &b).topics.is_empty());
    }
}

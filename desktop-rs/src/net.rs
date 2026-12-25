//! Đăng nhập Google (trình duyệt + 127.0.0.1, PKCE) và đồng bộ Google Drive (drive.file).

use crate::model::{merge, Notebook};
use crate::repo;
use base64::Engine;
use serde_json::Value;
use sha2::{Digest, Sha256};
use std::io::{BufRead, BufReader, Read, Write};
use std::net::TcpListener;
use std::sync::Mutex;
use std::time::{Duration, Instant};

pub const CLIENT_ID: &str = "886336885121-fm23s8k3jn0am5mb2ss3gm52q79b6ksm.apps.googleusercontent.com";
/// Ghi vào lúc build bởi GitHub Actions (Secret DESKTOP_CLIENT_SECRET).
pub const CLIENT_SECRET: Option<&str> = option_env!("TNL_CLIENT_SECRET");
const SCOPES: &str = "openid email profile https://www.googleapis.com/auth/drive.file";
const API: &str = "https://www.googleapis.com/drive/v3";
const UPLOAD: &str = "https://www.googleapis.com/upload/drive/v3";
const FOLDER_MIME: &str = "application/vnd.google-apps.folder";
pub const FOLDER: &str = "TNL SnapNote";

#[derive(Debug)]
pub enum NetError {
    NeedsSignIn(String),
    Http(u16, String),
    Io(String),
    Other(String),
}

impl std::fmt::Display for NetError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            NetError::NeedsSignIn(s) => write!(f, "{s}"),
            NetError::Http(c, s) => write!(f, "Lỗi Google {c}: {}", s.chars().take(120).collect::<String>()),
            NetError::Io(s) => write!(f, "Không kết nối được: {s}"),
            NetError::Other(s) => write!(f, "{s}"),
        }
    }
}

fn agent() -> ureq::Agent {
    ureq::AgentBuilder::new().timeout_connect(Duration::from_secs(20)).timeout(Duration::from_secs(120)).build()
}

fn map_err(e: ureq::Error) -> NetError {
    match e {
        ureq::Error::Status(code, resp) => NetError::Http(code, resp.into_string().unwrap_or_default()),
        ureq::Error::Transport(t) => NetError::Io(t.to_string()),
    }
}

fn read_json(r: ureq::Response) -> Result<Value, NetError> {
    let s = r.into_string().map_err(|e| NetError::Io(e.to_string()))?;
    if s.trim().is_empty() {
        return Ok(Value::Null);
    }
    serde_json::from_str(&s).map_err(|e| NetError::Other(e.to_string()))
}

// ---------------- OAuth ----------------

pub struct UserInfo {
    pub email: String,
    pub name: Option<String>,
    pub picture: Option<String>,
}

static TOKEN: Mutex<Option<(String, Instant)>> = Mutex::new(None);
static CANCEL: Mutex<bool> = Mutex::new(false);

fn b64url(b: &[u8]) -> String {
    base64::engine::general_purpose::URL_SAFE_NO_PAD.encode(b)
}

fn random_bytes(n: usize) -> Vec<u8> {
    use rand::RngCore;
    let mut v = vec![0u8; n];
    rand::thread_rng().fill_bytes(&mut v);
    v
}

pub fn cancel_sign_in() {
    *CANCEL.lock().unwrap() = true;
}

/// Mở trình duyệt, chờ Google chuyển về 127.0.0.1. Trả về (refresh token, người dùng).
pub fn sign_in() -> Result<(String, UserInfo), NetError> {
    let secret = CLIENT_SECRET.filter(|s| !s.is_empty()).ok_or_else(|| {
        NetError::Other("Bản build này thiếu client secret (Secret DESKTOP_CLIENT_SECRET trên GitHub)".into())
    })?;
    *CANCEL.lock().unwrap() = false;
    let listener = TcpListener::bind("127.0.0.1:0").map_err(|e| NetError::Io(e.to_string()))?;
    listener.set_nonblocking(true).ok();
    let port = listener.local_addr().map_err(|e| NetError::Io(e.to_string()))?.port();
    let redirect = format!("http://127.0.0.1:{port}");
    let verifier = b64url(&random_bytes(48));
    let challenge = b64url(&Sha256::digest(verifier.as_bytes()));
    let state = b64url(&random_bytes(16));
    let url = format!(
        "https://accounts.google.com/o/oauth2/v2/auth?client_id={}&redirect_uri={}&response_type=code&scope={}&code_challenge={}&code_challenge_method=S256&access_type=offline&prompt={}&state={}",
        urlencoding::encode(CLIENT_ID),
        urlencoding::encode(&redirect),
        urlencoding::encode(SCOPES),
        challenge,
        urlencoding::encode("consent select_account"),
        state
    );
    let _ = open::that(&url);

    let deadline = Instant::now() + Duration::from_secs(300);
    let code = loop {
        if *CANCEL.lock().unwrap() {
            return Err(NetError::Other("Đã huỷ đăng nhập".into()));
        }
        if Instant::now() > deadline {
            return Err(NetError::Other("Hết thời gian chờ đăng nhập".into()));
        }
        match listener.accept() {
            Ok((mut stream, _)) => {
                stream.set_nonblocking(false).ok();
                stream.set_read_timeout(Some(Duration::from_secs(5))).ok();
                let mut line = String::new();
                let _ = BufReader::new(&stream).read_line(&mut line);
                let path = line.split_whitespace().nth(1).unwrap_or("").to_string();
                let query = path.split_once('?').map(|x| x.1).unwrap_or("");
                let mut params = std::collections::HashMap::new();
                for kv in query.split('&') {
                    if let Some((k, v)) = kv.split_once('=') {
                        params.insert(
                            urlencoding::decode(k).map(|x| x.into_owned()).unwrap_or_default(),
                            urlencoding::decode(&v.replace('+', " ")).map(|x| x.into_owned()).unwrap_or_default(),
                        );
                    }
                }
                let ours = params.get("state").map(|s| s == &state).unwrap_or(false);
                let html = if ours && params.contains_key("code") {
                    "<h2 style='font-family:sans-serif;color:#0F5C63'>Đăng nhập xong. Quay lại TNL SnapNote.</h2>"
                } else if ours {
                    "<h2 style='font-family:sans-serif;color:#D92D20'>Đăng nhập chưa thành công.</h2>"
                } else {
                    "<p>TNL SnapNote</p>"
                };
                let body = format!("<!doctype html><html><head><meta charset='utf-8'><title>TNL SnapNote</title></head><body>{html}</body></html>");
                let _ = write!(
                    stream,
                    "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                    body.as_bytes().len(),
                    body
                );
                let _ = stream.flush();
                if ours {
                    if let Some(c) = params.get("code") {
                        break c.clone();
                    }
                    return Err(NetError::Other(format!("Google báo lỗi: {}", params.get("error").cloned().unwrap_or_default())));
                }
            }
            Err(_) => std::thread::sleep(Duration::from_millis(150)),
        }
    };

    let r = agent()
        .post("https://oauth2.googleapis.com/token")
        .send_form(&[
            ("code", code.as_str()),
            ("client_id", CLIENT_ID),
            ("client_secret", secret),
            ("redirect_uri", redirect.as_str()),
            ("grant_type", "authorization_code"),
            ("code_verifier", verifier.as_str()),
        ])
        .map_err(map_err)?;
    let tok = read_json(r)?;
    let refresh = tok["refresh_token"].as_str().ok_or_else(|| NetError::Other("Google không trả refresh token".into()))?.to_string();
    let access = tok["access_token"].as_str().unwrap_or_default().to_string();
    let exp = tok["expires_in"].as_u64().unwrap_or(3600);
    *TOKEN.lock().unwrap() = Some((access.clone(), Instant::now() + Duration::from_secs(exp)));
    let user = user_info(&access)?;
    Ok((refresh, user))
}

pub fn user_info(token: &str) -> Result<UserInfo, NetError> {
    let r = agent()
        .get("https://openidconnect.googleapis.com/v1/userinfo")
        .set("Authorization", &format!("Bearer {token}"))
        .call()
        .map_err(map_err)?;
    let v = read_json(r)?;
    Ok(UserInfo {
        email: v["email"].as_str().unwrap_or_default().to_string(),
        name: v["name"].as_str().map(|s| s.to_string()),
        picture: v["picture"].as_str().map(|s| s.to_string()),
    })
}

pub fn forget_token() {
    *TOKEN.lock().unwrap() = None;
}

/// Access token còn hạn (tự làm mới bằng refresh token).
pub fn access_token(refresh: Option<String>) -> Result<String, NetError> {
    if let Some((t, exp)) = TOKEN.lock().unwrap().clone() {
        if Instant::now() + Duration::from_secs(60) < exp {
            return Ok(t);
        }
    }
    let refresh = refresh.ok_or_else(|| NetError::NeedsSignIn("Chưa đăng nhập".into()))?;
    let secret = CLIENT_SECRET.unwrap_or("");
    let r = agent()
        .post("https://oauth2.googleapis.com/token")
        .send_form(&[
            ("refresh_token", refresh.as_str()),
            ("client_id", CLIENT_ID),
            ("client_secret", secret),
            ("grant_type", "refresh_token"),
        ]);
    let r = match r {
        Ok(r) => r,
        Err(ureq::Error::Status(400, _)) | Err(ureq::Error::Status(401, _)) => {
            return Err(NetError::NeedsSignIn("Phiên đăng nhập hết hạn – đăng nhập lại".into()))
        }
        Err(e) => return Err(map_err(e)),
    };
    let v = read_json(r)?;
    let t = v["access_token"].as_str().unwrap_or_default().to_string();
    let exp = v["expires_in"].as_u64().unwrap_or(3600);
    *TOKEN.lock().unwrap() = Some((t.clone(), Instant::now() + Duration::from_secs(exp)));
    Ok(t)
}

// ---------------- Drive ----------------

struct Drive {
    token: String,
    agent: ureq::Agent,
}

struct RemoteFile {
    id: String,
    name: String,
    created: String,
}

impl Drive {
    fn auth(&self) -> String {
        format!("Bearer {}", self.token)
    }

    fn list(&self, q: &str) -> Result<Vec<RemoteFile>, NetError> {
        let mut out = Vec::new();
        let mut page: Option<String> = None;
        loop {
            let mut req = self
                .agent
                .get(&format!("{API}/files"))
                .set("Authorization", &self.auth())
                .query("q", q)
                .query("pageSize", "1000")
                .query("spaces", "drive")
                .query("fields", "nextPageToken,files(id,name,createdTime)");
            if let Some(p) = &page {
                req = req.query("pageToken", p);
            }
            let v = read_json(req.call().map_err(map_err)?)?;
            if let Some(arr) = v["files"].as_array() {
                for f in arr {
                    out.push(RemoteFile {
                        id: f["id"].as_str().unwrap_or_default().to_string(),
                        name: f["name"].as_str().unwrap_or_default().to_string(),
                        created: f["createdTime"].as_str().unwrap_or_default().to_string(),
                    });
                }
            }
            page = v["nextPageToken"].as_str().map(|s| s.to_string()).filter(|s| !s.is_empty());
            if page.is_none() {
                break;
            }
        }
        Ok(out)
    }

    fn find_child(&self, parent: &str, name: &str, folder: bool) -> Result<Option<RemoteFile>, NetError> {
        let mut q = format!("name = '{name}' and '{parent}' in parents and trashed = false");
        if folder {
            q.push_str(&format!(" and mimeType = '{FOLDER_MIME}'"));
        }
        Ok(self.list(&q)?.into_iter().next())
    }

    fn ensure_folder(&self, parent: &str, name: &str) -> Result<String, NetError> {
        if let Some(f) = self.find_child(parent, name, true)? {
            return Ok(f.id);
        }
        let body = serde_json::json!({ "name": name, "mimeType": FOLDER_MIME, "parents": [parent] });
        let v = read_json(
            self.agent
                .post(&format!("{API}/files?fields=id"))
                .set("Authorization", &self.auth())
                .send_json(body)
                .map_err(map_err)?,
        )?;
        Ok(v["id"].as_str().unwrap_or_default().to_string())
    }

    fn download(&self, id: &str) -> Result<Vec<u8>, NetError> {
        let r = self
            .agent
            .get(&format!("{API}/files/{id}?alt=media"))
            .set("Authorization", &self.auth())
            .call()
            .map_err(map_err)?;
        let mut buf = Vec::new();
        r.into_reader().read_to_end(&mut buf).map_err(|e| NetError::Io(e.to_string()))?;
        Ok(buf)
    }

    fn create(&self, parent: &str, name: &str, mime: &str, data: &[u8]) -> Result<(), NetError> {
        let boundary = format!("tnl{}", crate::model::now_ms());
        let meta = serde_json::json!({ "name": name, "parents": [parent] }).to_string();
        let mut body = Vec::with_capacity(data.len() + 512);
        body.extend_from_slice(format!("--{boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n{meta}\r\n").as_bytes());
        body.extend_from_slice(format!("--{boundary}\r\nContent-Type: {mime}\r\n\r\n").as_bytes());
        body.extend_from_slice(data);
        body.extend_from_slice(format!("\r\n--{boundary}--\r\n").as_bytes());
        self.agent
            .post(&format!("{UPLOAD}/files?uploadType=multipart&fields=id"))
            .set("Authorization", &self.auth())
            .set("Content-Type", &format!("multipart/related; boundary={boundary}"))
            .send_bytes(&body)
            .map_err(map_err)?;
        Ok(())
    }

    fn update(&self, id: &str, mime: &str, data: &[u8]) -> Result<(), NetError> {
        self.agent
            .request("PATCH", &format!("{UPLOAD}/files/{id}?uploadType=media&fields=id"))
            .set("Authorization", &self.auth())
            .set("Content-Type", mime)
            .send_bytes(data)
            .map_err(map_err)?;
        Ok(())
    }

    fn trash(&self, id: &str) -> Result<(), NetError> {
        self.agent
            .request("PATCH", &format!("{API}/files/{id}?fields=id"))
            .set("Authorization", &self.auth())
            .send_json(serde_json::json!({ "trashed": true }))
            .map_err(map_err)?;
        Ok(())
    }
}

/// Một lượt đồng bộ: gộp notebook.json, tải ảnh lên/về, ghi kết quả về máy.
pub fn sync_once(token: &str, progress: &dyn Fn(String)) -> Result<(), NetError> {
    let drive = Drive { token: token.to_string(), agent: agent() };
    let folder = drive.ensure_folder("root", FOLDER)?;
    let img_folder = drive.ensure_folder(&folder, "images")?;

    let manifest = drive.find_child(&folder, "notebook.json", false)?;
    let remote: Option<Notebook> = match &manifest {
        Some(m) => Notebook::from_json(&String::from_utf8_lossy(&drive.download(&m.id)?)),
        None => None,
    };
    let local = repo::snapshot();
    let merged = match &remote {
        Some(r) => merge(&local, r),
        None => merge(&local, &local),
    };

    let remote_imgs = drive.list(&format!("'{img_folder}' in parents and trashed = false"))?;
    let needed: std::collections::HashSet<String> = merged.entries.iter().map(|e| e.image_file.clone()).collect();
    let mut up = 0;
    let mut down = 0;
    for name in &needed {
        let f = repo::image_file(name);
        let r = remote_imgs.iter().find(|x| &x.name == name);
        match (r, f.exists()) {
            (None, true) => {
                up += 1;
                progress(format!("Đang tải ảnh lên… {up}"));
                let data = std::fs::read(&f).map_err(|e| NetError::Io(e.to_string()))?;
                drive.create(&img_folder, name, "image/jpeg", &data)?;
            }
            (Some(r), false) => {
                down += 1;
                progress(format!("Đang tải ảnh về… {down}"));
                let data = drive.download(&r.id)?;
                let tmp = f.with_extension("part");
                std::fs::write(&tmp, data).map_err(|e| NetError::Io(e.to_string()))?;
                let _ = std::fs::rename(&tmp, &f);
            }
            _ => {}
        }
    }
    // Ảnh của mục đã xoá → thùng rác Drive (chỉ ảnh cũ hơn 1 ngày).
    let cutoff = chrono::Utc::now() - chrono::Duration::days(1);
    let cutoff_s = cutoff.format("%Y-%m-%dT%H:%M:%S").to_string();
    for r in &remote_imgs {
        if !needed.contains(&r.name) && !r.created.is_empty() && r.created < cutoff_s {
            let _ = drive.trash(&r.id);
        }
    }

    let json = merged.to_json();
    match &manifest {
        None => drive.create(&folder, "notebook.json", "application/json", json.as_bytes())?,
        Some(m) => drive.update(&m.id, "application/json", json.as_bytes())?,
    }
    repo::apply_merged(&merged);
    Ok(())
}

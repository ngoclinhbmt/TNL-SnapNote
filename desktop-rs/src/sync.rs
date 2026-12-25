//! Đồng bộ chạy nền: khi mở app, 20 giây sau thay đổi, mỗi 5 phút, hoặc bấm tay.

use crate::net::{self, NetError};
use crate::repo;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{channel, RecvTimeoutError, Sender};
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};

#[derive(Clone, Debug, Default)]
pub struct Status {
    pub running: bool,
    pub message: Option<String>,
    pub error: bool,
    pub needs_sign_in: bool,
    pub last_at: i64,
}

static STATUS: Mutex<Status> = Mutex::new(Status { running: false, message: None, error: false, needs_sign_in: false, last_at: 0 });
static ACCOUNT: Mutex<Option<(String, Option<String>)>> = Mutex::new(None);
static AUTO: AtomicBool = AtomicBool::new(true);
static TX: OnceLock<Mutex<Sender<u64>>> = OnceLock::new();

pub fn status() -> Status {
    STATUS.lock().unwrap().clone()
}

fn set(f: impl FnOnce(&mut Status)) {
    let mut s = STATUS.lock().unwrap();
    f(&mut s);
    repo::REVISION.fetch_add(0, Ordering::SeqCst);
}

pub fn set_account(acc: Option<(String, Option<String>)>) {
    *ACCOUNT.lock().unwrap() = acc;
}

pub fn set_auto(on: bool) {
    AUTO.store(on, Ordering::SeqCst);
}

fn signed_in() -> bool {
    ACCOUNT.lock().unwrap().is_some()
}

pub fn request(delay_ms: u64) {
    if let Some(tx) = TX.get() {
        let _ = tx.lock().unwrap().send(delay_ms);
    }
}

pub fn on_local_change() {
    if AUTO.load(Ordering::SeqCst) && signed_in() {
        request(20_000);
    }
}

pub fn start(last_at: i64) {
    set(|s| s.last_at = last_at);
    let (tx, rx) = channel::<u64>();
    let _ = TX.set(Mutex::new(tx));
    std::thread::spawn(move || loop {
        let Ok(first) = rx.recv() else { return };
        let mut deadline = Instant::now() + Duration::from_millis(first);
        loop {
            let now = Instant::now();
            if now >= deadline {
                break;
            }
            match rx.recv_timeout(deadline - now) {
                Ok(d) => {
                    let nd = Instant::now() + Duration::from_millis(d);
                    if d == 0 || nd < deadline {
                        deadline = nd.min(deadline);
                    } else {
                        deadline = nd;
                    }
                }
                Err(RecvTimeoutError::Timeout) => break,
                Err(RecvTimeoutError::Disconnected) => return,
            }
        }
        run_once();
    });
    std::thread::spawn(|| loop {
        std::thread::sleep(Duration::from_secs(300));
        if AUTO.load(Ordering::SeqCst) && signed_in() {
            request(0);
        }
    });
    if AUTO.load(Ordering::SeqCst) && signed_in() {
        request(1500);
    }
}

fn run_once() {
    let Some((email, refresh)) = ACCOUNT.lock().unwrap().clone() else { return };
    if repo::owner().as_deref() != Some(email.as_str()) {
        return;
    }
    set(|s| {
        s.running = true;
        s.message = Some("Đang đồng bộ…".into());
        s.error = false;
    });
    let progress = |m: String| set(|s| s.message = Some(m));
    let result = (|| -> Result<(), NetError> {
        let token = net::access_token(refresh.clone())?;
        match net::sync_once(&token, &progress) {
            Err(NetError::Http(401, _)) => {
                net::forget_token();
                let t = net::access_token(refresh.clone())?;
                net::sync_once(&t, &progress)
            }
            r => r,
        }
    })();
    match result {
        Ok(()) => set(|s| {
            *s = Status { last_at: crate::model::now_ms(), ..Default::default() };
        }),
        Err(NetError::NeedsSignIn(m)) => set(|s| {
            s.running = false;
            s.message = Some(m);
            s.error = true;
            s.needs_sign_in = true;
        }),
        Err(NetError::Io(_)) => set(|s| {
            s.running = false;
            s.message = Some("Mất mạng – sẽ đồng bộ sau".into());
            s.error = false;
        }),
        Err(e) => set(|s| {
            s.running = false;
            s.message = Some(e.to_string());
            s.error = true;
        }),
    }
}

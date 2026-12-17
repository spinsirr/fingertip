mod bridge;
mod dialog;
mod tray;

use objc2::runtime::ProtocolObject;
use objc2_app_kit::NSApplication;
use objc2_foundation::{MainThreadMarker, NSBundle};
use std::sync::OnceLock;

fn tr(en: &'static str, zh: &'static str) -> &'static str {
    static CHINESE: OnceLock<bool> = OnceLock::new();
    if *CHINESE.get_or_init(|| {
        NSBundle::mainBundle()
            .preferredLocalizations()
            .firstObject()
            .is_some_and(|s| s.to_string().starts_with("zh-Hans"))
    }) {
        zh
    } else {
        en
    }
}

fn main() {
    let mtm = MainThreadMarker::new().expect("Start Fingertip on the main thread");
    let app = NSApplication::sharedApplication(mtm);
    let controller = tray::Controller::new(mtm);
    app.setDelegate(Some(ProtocolObject::from_ref(&*controller)));
    app.run();
}

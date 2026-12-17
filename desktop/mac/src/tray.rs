use crate::bridge::{self, Reply, Request, State};
use crate::{dialog, tr};
use dispatch2::{DispatchQueue, MainThreadBound};
use objc2::rc::Retained;
use objc2::runtime::{AnyObject, ProtocolObject, Sel};
use objc2::{AnyThread, DefinedClass, MainThreadOnly, Message, define_class, msg_send, sel};
use objc2_app_kit::{
    NSAccessibility, NSApplication, NSApplicationDelegate, NSEventModifierFlags, NSImage, NSMenu,
    NSMenuDelegate, NSMenuItem, NSStatusBar, NSStatusItem, NSVariableStatusItemLength,
};
use objc2_foundation::{
    MainThreadMarker, NSData, NSNotification, NSObject, NSObjectProtocol, NSString, ns_string,
};
use std::cell::Cell;
use std::process::Command;

const MARK: &[u8] =
    br#"<svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 72 72">
    <circle cx="19" cy="52" r="13"/>
    <path d="M19 25 A27 27 0 0 1 46 52 M19 9 A43 43 0 0 1 62 52"
          fill="none" stroke="black" stroke-width="6" stroke-linecap="round"/>
</svg>"#;

pub struct Items {
    status: Retained<NSStatusItem>,
    phone: Retained<NSMenuItem>,
    divider: Retained<NSMenuItem>,
    check: Retained<NSMenuItem>,
    tailscale: Retained<NSMenuItem>,
    pair: Retained<NSMenuItem>,
    manual: Retained<NSMenuItem>,
    state: Cell<Option<State>>,
    busy: Cell<bool>,
    showing_result: Cell<bool>,
}

define_class!(
    #[unsafe(super = NSObject)]
    #[thread_kind = MainThreadOnly]
    #[ivars = Items]
    pub struct Controller;

    unsafe impl NSObjectProtocol for Controller {}

    unsafe impl NSApplicationDelegate for Controller {
        #[unsafe(method(applicationDidFinishLaunching:))]
        fn launched(&self, _: &NSNotification) {
            self.request(Request::Status, true);
        }

        #[unsafe(method(applicationShouldHandleReopen:hasVisibleWindows:))]
        fn reopen(&self, _: &NSApplication, visible: bool) -> bool {
            if !visible { self.open_menu(); }
            false
        }
    }

    unsafe impl NSMenuDelegate for Controller {
        #[unsafe(method(menuWillOpen:))]
        fn will_open(&self, _: &NSMenu) {
            if !self.ivars().showing_result.get() {
                self.request(Request::Status, false);
            }
        }
    }

    impl Controller {
        #[unsafe(method(check:))]
        fn check(&self, _: &AnyObject) {
            self.request(Request::Status, true);
        }

        #[unsafe(method(pair:))]
        fn pair(&self, item: &NSMenuItem) {
            self.request(Request::Discover { manual: item.isAlternate() }, false);
        }

        #[unsafe(method(details:))]
        fn details(&self, _: &AnyObject) {
            let mtm = self.mtm();
            NSApplication::sharedApplication(mtm).activate();
            dialog::message(mtm, &self.ivars().phone.title().to_string(), detail(self.ivars().state.get()));
        }

        #[unsafe(method(openTailscale:))]
        fn open_tailscale(&self, _: &AnyObject) {
            if !Command::new("/usr/bin/open").args(["-a", "Tailscale"])
                .status().is_ok_and(|s| s.success()) {
                dialog::message(self.mtm(), "Tailscale",
                    tr("Cannot open Tailscale. Check that it is installed.", "无法打开 Tailscale，请确认已安装。"));
            }
        }

        #[unsafe(method(quit:))]
        fn quit(&self, _: &AnyObject) {
            NSApplication::sharedApplication(self.mtm()).terminate(None);
        }
    }
);

fn symbol(name: &str) -> Option<Retained<NSImage>> {
    NSImage::imageWithSystemSymbolName_accessibilityDescription(&NSString::from_str(name), None)
}

fn detail(state: Option<State>) -> &'static str {
    match state {
        Some(State::Ready) => tr(
            "The phone responded. Manage access in Fingertip on your phone.",
            "手机已响应。可在手机的 Fingertip 中管理访问权限。",
        ),
        Some(State::Paired) => tr(
            "Restart your MCP client to use this phone.",
            "请重启 MCP 客户端以使用这台手机。",
        ),
        Some(State::Offline) => tr(
            "Connect Tailscale on this Mac and check again.",
            "请在这台 Mac 上连接 Tailscale，然后重新检查。",
        ),
        Some(State::Unavailable) => tr(
            "Open Tailscale on this Mac or enter the phone address manually.",
            "请在 Mac 上打开 Tailscale，或手动输入手机地址。",
        ),
        Some(State::Unreachable) => tr(
            "Check Tailscale on the phone. In Fingertip, tap “Start paired access”.",
            "请检查手机上的 Tailscale。在 Fingertip 中点「开启配对访问」。",
        ),
        Some(State::Refused) => tr(
            "Check the list of paired computers in Fingertip on the phone.",
            "请在手机上的 Fingertip 中检查已配对电脑列表。",
        ),
        Some(State::Failed) => tr(
            "Check the pairing on your phone before trying again.",
            "请先在手机上检查配对记录，然后重试。",
        ),
        Some(State::Unpaired) => tr("Select Pair a Phone to connect.", "请选择「配对手机」。"),
        None => tr(
            "Check that Node.js is installed on this Mac.",
            "请确认此 Mac 已安装 Node.js。",
        ),
    }
}

impl Controller {
    pub fn new(mtm: MainThreadMarker) -> Retained<Self> {
        let status =
            NSStatusBar::systemStatusBar().statusItemWithLength(NSVariableStatusItemLength);
        let button = status.button(mtm).expect("Missing menu bar button");
        let icon = NSImage::initWithData(NSImage::alloc(), &NSData::with_bytes(MARK))
            .expect("Cannot load the Fingertip menu bar icon");
        icon.setTemplate(true);
        button.setImage(Some(&icon));
        button.setAccessibilityLabel(Some(ns_string!("Fingertip")));
        button.setToolTip(Some(ns_string!("Fingertip")));

        let menu = NSMenu::initWithTitle(NSMenu::alloc(mtm), ns_string!("Fingertip"));
        menu.setAutoenablesItems(false);
        menu.setMinimumWidth(248.);
        menu.addItem(&NSMenuItem::sectionHeaderWithTitle(
            ns_string!("Fingertip"),
            mtm,
        ));
        let row = |title: &str, image: &str, key: &str, action: Sel| {
            // All selectors below take the menu item as their only argument.
            let item = unsafe {
                NSMenuItem::initWithTitle_action_keyEquivalent(
                    NSMenuItem::alloc(mtm),
                    &NSString::from_str(title),
                    Some(action),
                    &NSString::from_str(key),
                )
            };
            item.setImage(symbol(image).as_deref());
            menu.addItem(&item);
            item
        };
        let phone = row(
            tr("Checking connection…", "正在检查连接…"),
            "smartphone",
            "",
            sel!(details:),
        );
        let divider = NSMenuItem::separatorItem(mtm);
        menu.addItem(&divider);
        let check = row(
            tr("Check Connection", "检查连接"),
            "arrow.clockwise",
            "r",
            sel!(check:),
        );
        let tailscale = row(
            tr("Open Tailscale", "打开 Tailscale"),
            "arrow.up.forward.app",
            "",
            sel!(openTailscale:),
        );
        tailscale.setHidden(true);
        let pair = row(
            tr("Pair a Phone…", "配对手机…"),
            "plus.circle",
            "p",
            sel!(pair:),
        );
        let manual = row(
            tr("Enter Phone Address…", "手动输入地址…"),
            "keyboard",
            "p",
            sel!(pair:),
        );
        manual.setAlternate(true);
        manual.setKeyEquivalentModifierMask(
            NSEventModifierFlags::Command | NSEventModifierFlags::Option,
        );
        menu.addItem(&NSMenuItem::separatorItem(mtm));
        let quit = row(
            tr("Quit Fingertip", "退出 Fingertip"),
            "power",
            "q",
            sel!(quit:),
        );

        status.setMenu(Some(&menu));
        let this = Self::alloc(mtm).set_ivars(Items {
            status,
            phone,
            divider,
            check,
            tailscale,
            pair,
            manual,
            state: Cell::new(None),
            busy: Cell::new(false),
            showing_result: Cell::new(false),
        });
        let controller: Retained<Self> = unsafe { msg_send![super(this), init] };
        let ui = controller.ivars();
        // AppKit holds weak targets. The application keeps the controller alive.
        for item in [
            &ui.phone,
            &ui.check,
            &ui.tailscale,
            &ui.pair,
            &ui.manual,
            &quit,
        ] {
            unsafe { item.setTarget(Some(&controller)) };
        }
        menu.setDelegate(Some(ProtocolObject::from_ref(&*controller)));
        controller
    }

    fn open_menu(&self) {
        if let Some(button) = self.ivars().status.button(self.mtm()) {
            unsafe { button.performClick(None) };
        }
    }

    fn request(&self, request: Request, show_result: bool) {
        let ui = self.ivars();
        if ui.busy.replace(true) {
            return;
        }
        ui.check.setEnabled(false);
        ui.pair.setEnabled(false);
        ui.manual.setEnabled(false);
        let controller = MainThreadBound::new(self.retain(), self.mtm());
        std::thread::spawn(move || {
            let discover = matches!(request, Request::Discover { .. });
            let manual = matches!(request, Request::Discover { manual: true });
            let pairing = matches!(request, Request::Pair { .. });
            let result = bridge::run(request);
            DispatchQueue::main().exec_async(move || {
                let mtm = MainThreadMarker::new().expect("AppKit main queue");
                let controller = controller.into_inner(mtm);
                let ui = controller.ivars();
                ui.busy.set(false);
                ui.check.setEnabled(true);
                ui.pair.setEnabled(true);
                ui.manual.setEnabled(true);
                let reply = match result {
                    Ok(reply) => reply,
                    Err(error) => {
                        eprintln!("Cannot run the Fingertip helper: {error}");
                        controller.render(None);
                        if discover || pairing {
                            dialog::message(mtm, "Fingertip", detail(None));
                        }
                        return;
                    }
                };
                if discover {
                    NSApplication::sharedApplication(mtm).activate();
                    if reply.state == State::Offline || reply.state == State::Failed {
                        dialog::message(mtm, "Fingertip", detail(Some(reply.state)));
                    } else if let Some(request) = dialog::pairing(mtm, &reply, manual) {
                        controller.request(request, true);
                    }
                    return;
                }
                if pairing && reply.state != State::Paired {
                    let message = match reply.state {
                        State::Refused => tr(
                            "Check the six-digit code. Get a new one if it expired.",
                            "请检查六位配对码。过期后请获取新码。",
                        ),
                        State::Unreachable => tr(
                            "Check Tailscale and tap “Pair a computer” on the phone.",
                            "请检查 Tailscale，在手机上点「配对电脑」。",
                        ),
                        _ => detail(Some(reply.state)),
                    };
                    dialog::message(mtm, tr("Could not pair", "无法配对"), message);
                    return;
                }
                controller.render(Some(&reply));
                if show_result {
                    ui.showing_result.set(true);
                    controller.open_menu();
                    ui.showing_result.set(false);
                }
            });
        });
    }

    fn render(&self, reply: Option<&Reply>) {
        let ui = self.ivars();
        let state = reply.map(|r| r.state);
        ui.state.set(state);
        let unpaired = state == Some(State::Unpaired);
        let connected = matches!(state, Some(State::Ready | State::Paired));
        let network = matches!(
            state,
            Some(State::Unreachable | State::Unavailable | State::Offline)
        );
        let subtitle = match state {
            Some(State::Ready) => tr("Connected", "已连接"),
            Some(State::Paired) => tr("Paired", "已配对"),
            Some(State::Offline) => {
                tr("Tailscale disconnected on Mac", "Mac 上的 Tailscale 已断开")
            }
            Some(State::Unavailable) => tr("Cannot check Tailscale", "无法检查 Tailscale"),
            Some(State::Unreachable) => tr("No response from Fingertip", "Fingertip 无响应"),
            Some(State::Refused) => tr("Access denied", "访问被拒绝"),
            _ => tr("Connection check failed", "连接检查失败"),
        };
        let name = reply
            .and_then(|r| r.phone.as_ref())
            .map(|p| p.name.replace('_', " "))
            .unwrap_or_else(|| tr("Android phone", "Android 手机").to_owned());
        ui.phone.setTitle(&NSString::from_str(&name));
        ui.phone.setSubtitle(Some(&NSString::from_str(subtitle)));
        ui.phone
            .setToolTip(Some(&NSString::from_str(detail(state))));
        let mark = symbol(if connected {
            "checkmark"
        } else {
            "exclamationmark.triangle"
        });
        unsafe { ui.phone.setOnStateImage(mark.as_deref()) };
        ui.phone.setState(1);
        ui.phone.setHidden(unpaired);
        ui.divider.setHidden(unpaired);
        ui.check.setHidden(unpaired);
        ui.tailscale.setHidden(!network);
        let nearby = reply
            .filter(|_| unpaired)
            .map(|r| match r.phones.as_slice() {
                [only] => format!(
                    "{} {}",
                    only.name.replace('_', " "),
                    tr("on Tailscale", "已连接 Tailscale")
                ),
                [] => tr("No Android phone found", "未发现 Android 手机").to_owned(),
                _ => tr("Select a phone on Tailscale", "选择 Tailscale 上的手机").to_owned(),
            });
        ui.pair
            .setSubtitle(nearby.as_deref().map(NSString::from_str).as_deref());
    }
}

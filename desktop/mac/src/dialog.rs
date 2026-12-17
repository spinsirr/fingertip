use crate::bridge::{Phone, Reply, Request};
use crate::tr;
use objc2::rc::Retained;
use objc2::runtime::ProtocolObject;
use objc2::{DefinedClass, MainThreadOnly, Message, define_class, msg_send};
use objc2_app_kit::{
    NSAlert, NSAlertFirstButtonReturn, NSAlertSecondButtonReturn, NSAlertThirdButtonReturn,
    NSButton, NSControlSize, NSControlTextEditingDelegate, NSFont, NSModalResponse, NSPopUpButton,
    NSSecureTextField, NSTextAlignment, NSTextField, NSTextFieldBezelStyle, NSTextFieldDelegate,
};
use objc2_foundation::{
    MainThreadMarker, NSNotification, NSObject, NSObjectProtocol, NSPoint, NSRect, NSSize,
    NSString, ns_string,
};
use std::net::Ipv4Addr;
use zeroize::Zeroizing;

fn valid_code(value: &NSString) -> bool {
    let digits = u16::from(b'0')..=u16::from(b'9');
    value.length() == 6 && (0..6).all(|i| digits.contains(&value.characterAtIndex(i)))
}

fn valid_address(value: &NSString) -> bool {
    value
        .to_string()
        .parse::<Ipv4Addr>()
        .is_ok_and(|ip| matches!(ip.octets(), [100, 64..=127, _, _]))
}

struct Validation {
    field: Retained<NSTextField>,
    button: Retained<NSButton>,
    valid: fn(&NSString) -> bool,
}

define_class!(
    #[unsafe(super = NSObject)]
    #[thread_kind = MainThreadOnly]
    #[ivars = Validation]
    struct FingertipInputDelegate;

    unsafe impl NSObjectProtocol for FingertipInputDelegate {}
    unsafe impl NSTextFieldDelegate for FingertipInputDelegate {}

    unsafe impl NSControlTextEditingDelegate for FingertipInputDelegate {
        #[unsafe(method(controlTextDidChange:))]
        fn changed(&self, _: &NSNotification) {
            let v = self.ivars();
            v.button.setEnabled((v.valid)(&v.field.stringValue()));
        }
    }
);

fn alert(mtm: MainThreadMarker, title: &str, detail: &str) -> Retained<NSAlert> {
    let dialog = NSAlert::new(mtm);
    dialog.setMessageText(&NSString::from_str(title));
    dialog.setInformativeText(&NSString::from_str(detail));
    dialog
}

pub fn message(mtm: MainThreadMarker, title: &str, detail: &str) {
    alert(mtm, title, detail).runModal();
}

fn cancel(dialog: &NSAlert) {
    dialog
        .addButtonWithTitle(&NSString::from_str(tr("Cancel", "取消")))
        .setKeyEquivalent(ns_string!("\u{1b}"));
}

fn manual_option(dialog: &NSAlert) {
    dialog.addButtonWithTitle(&NSString::from_str(tr(
        "Enter Phone Address…",
        "手动输入地址…",
    )));
}

fn input(
    dialog: &NSAlert,
    field: &NSTextField,
    action: &str,
    valid: fn(&NSString) -> bool,
) -> NSModalResponse {
    field.setAlignment(NSTextAlignment::Center);
    field.setBezelStyle(NSTextFieldBezelStyle::RoundedBezel);
    field.setControlSize(NSControlSize::Large);
    field.setFont(Some(&NSFont::systemFontOfSize(15.)));
    field.setUsesSingleLineMode(true);
    dialog.setAccessoryView(Some(field));
    let button = dialog.addButtonWithTitle(&NSString::from_str(action));
    button.setEnabled(false);
    cancel(dialog);
    let this = FingertipInputDelegate::alloc(dialog.mtm()).set_ivars(Validation {
        field: field.retain(),
        button,
        valid,
    });
    let delegate: Retained<FingertipInputDelegate> = unsafe { msg_send![super(this), init] };
    unsafe { field.setDelegate(Some(ProtocolObject::from_ref(&*delegate))) };
    dialog.layout();
    let window = dialog.window();
    window.setInitialFirstResponder(Some(field));
    window.makeFirstResponder(Some(field));
    let response = dialog.runModal();
    unsafe { field.setDelegate(None) };
    response
}

const FIELD: NSRect = NSRect::new(NSPoint::ZERO, NSSize::new(260., 28.));

fn manual_phone(mtm: MainThreadMarker) -> Option<Phone> {
    let dialog = alert(
        mtm,
        tr("Pair a Phone", "配对手机"),
        tr(
            "Enter the Tailscale IPv4 address shown in Fingertip on your phone.",
            "请输入手机上 Fingertip 显示的 Tailscale IPv4 地址。",
        ),
    );
    let field = NSTextField::initWithFrame(NSTextField::alloc(mtm), FIELD);
    field.setPlaceholderString(Some(ns_string!("Tailscale IPv4")));
    let response = input(&dialog, &field, tr("Continue", "继续"), valid_address);
    if response != NSAlertFirstButtonReturn || !valid_address(&field.stringValue()) {
        return None;
    }
    let ip = field.stringValue().to_string();
    Some(Phone {
        name: ip.clone(),
        ip,
        id: None,
    })
}

fn choose_phone(mtm: MainThreadMarker, phones: &[Phone]) -> Option<Phone> {
    let dialog = alert(
        mtm,
        tr("Pair a Phone", "配对手机"),
        tr(
            "Select the phone that shows the code.",
            "请选择显示配对码的手机。",
        ),
    );
    let menu = NSPopUpButton::initWithFrame_pullsDown(NSPopUpButton::alloc(mtm), FIELD, false);
    for phone in phones {
        let label = format!("{} ({})", phone.name.replace('_', " "), phone.ip);
        menu.addItemWithTitle(&NSString::from_str(&label));
    }
    dialog.setAccessoryView(Some(&menu));
    dialog.addButtonWithTitle(&NSString::from_str(tr("Continue", "继续")));
    cancel(&dialog);
    manual_option(&dialog);
    match dialog.runModal() {
        r if r == NSAlertFirstButtonReturn => {
            phones.get(menu.indexOfSelectedItem() as usize).cloned()
        }
        r if r == NSAlertThirdButtonReturn => manual_phone(mtm),
        _ => None,
    }
}

fn confirm_replace(mtm: MainThreadMarker, previous: &Phone) -> bool {
    let dialog = alert(
        mtm,
        &format!(
            "{} {}?",
            tr("Replace", "替换"),
            previous.name.replace('_', " ")
        ),
        tr(
            "This Mac saves one phone. Replacing it removes the previous pairing from this Mac.",
            "这台 Mac 只能保存一部手机。替换后，这台 Mac 将移除原来的配对记录。",
        ),
    );
    cancel(&dialog);
    dialog
        .addButtonWithTitle(&NSString::from_str(tr("Replace", "替换")))
        .setHasDestructiveAction(true);
    dialog.runModal() == NSAlertSecondButtonReturn
}

pub fn pairing(mtm: MainThreadMarker, reply: &Reply, manual: bool) -> Option<Request> {
    let phone = match reply.phones.as_slice() {
        _ if manual => manual_phone(mtm)?,
        [] => manual_phone(mtm)?,
        [only] => only.clone(),
        phones => choose_phone(mtm, phones)?,
    };

    let dialog = alert(
        mtm,
        &format!("{} {}", tr("Pair", "配对"), phone.name.replace('_', " ")),
        tr(
            "Tap “Pair a computer” in Fingertip on your phone. Enter the six-digit code.",
            "在手机的 Fingertip 中轻点“配对电脑”。请输入六位配对码。",
        ),
    );
    let field = NSSecureTextField::initWithFrame(NSSecureTextField::alloc(mtm), FIELD);
    field.setPlaceholderString(Some(&NSString::from_str(tr("Pairing code", "配对码"))));
    let response = input(&dialog, &field, tr("Pair", "配对"), valid_code);
    let value = field.stringValue();
    field.setStringValue(ns_string!(""));
    if response != NSAlertFirstButtonReturn || !valid_code(&value) {
        return None;
    }
    if let Some(previous) = &reply.phone
        && !confirm_replace(mtm, previous)
    {
        return None;
    }
    Some(Request::Pair {
        phone,
        code: Zeroizing::new(value.to_string()),
        replace: reply.phone.clone(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pairing_accepts_only_six_ascii_digits_and_tailscale_ipv4() {
        assert!(valid_code(&NSString::from_str(&"0".repeat(6))));
        for value in ["", "12345", "1234567", "12345a", "１２３４５６", "12345 "] {
            assert!(!valid_code(&NSString::from_str(value)));
        }
        for ip in ["100.64.0.0", "100.127.255.255"] {
            assert!(valid_address(&NSString::from_str(ip)));
        }
        for ip in ["100.63.255.255", "100.128.0.0", "127.0.0.1", "100.64.0.256"] {
            assert!(!valid_address(&NSString::from_str(ip)));
        }
    }
}

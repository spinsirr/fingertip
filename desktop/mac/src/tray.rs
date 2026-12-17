use objc2::rc::Retained;
use objc2::runtime::AnyObject;
use objc2::{AnyThread, DefinedClass, MainThreadOnly, define_class, msg_send, sel};
use objc2_app_kit::{
    NSAccessibility, NSApplication, NSApplicationActivationPolicy, NSImage, NSScreen, NSStatusBar,
    NSStatusItem, NSVariableStatusItemLength,
};
use objc2_foundation::{MainThreadMarker, NSData, NSObject, ns_string};

const MARK: &[u8] =
    br#"<svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 72 72">
    <circle cx="19" cy="52" r="13"/>
    <path d="M19 25 A27 27 0 0 1 46 52 M19 9 A43 43 0 0 1 62 52"
          fill="none" stroke="black" stroke-width="6" stroke-linecap="round"/>
</svg>"#;

define_class!(
    #[unsafe(super = NSObject)]
    #[thread_kind = MainThreadOnly]
    #[ivars = Box<dyn Fn()>]
    struct FingertipTrayTarget;

    impl FingertipTrayTarget {
        #[unsafe(method(toggle:))]
        fn toggle(&self, _sender: &AnyObject) {
            (self.ivars())();
        }
    }
);

pub struct Tray {
    item: Retained<NSStatusItem>,
    target: Retained<FingertipTrayTarget>,
}

impl Tray {
    pub fn new(toggle: impl Fn() + 'static) -> Self {
        let mtm = MainThreadMarker::new().expect("Create the menu bar item on the main thread");
        let app = NSApplication::sharedApplication(mtm);
        assert!(app.setActivationPolicy(NSApplicationActivationPolicy::Accessory));

        let item = NSStatusBar::systemStatusBar().statusItemWithLength(NSVariableStatusItemLength);
        let button = item.button(mtm).expect("Missing menu bar button");
        let icon = NSImage::initWithData(NSImage::alloc(), &NSData::with_bytes(MARK))
            .expect("Cannot load the Fingertip menu bar icon");
        icon.setTemplate(true);
        button.setImage(Some(&icon));
        button.setAccessibilityLabel(Some(ns_string!("Fingertip")));
        button.setToolTip(Some(ns_string!("Fingertip")));

        let this = FingertipTrayTarget::alloc(mtm).set_ivars(Box::new(toggle));
        // AppKit keeps a weak target. Keep it alive until the item leaves the menu bar.
        let target: Retained<FingertipTrayTarget> = unsafe { msg_send![super(this), init] };
        unsafe {
            button.setTarget(Some(&target));
            button.setAction(Some(sel!(toggle:)));
        }
        Self { item, target }
    }

    pub fn origin(&self, width: f32) -> (f32, f32) {
        let mtm = self.target.mtm();
        let window = self
            .item
            .button(mtm)
            .and_then(|button| button.window())
            .expect("Missing menu bar window");
        let frame = window.frame();
        let visible = window
            .screen()
            .expect("Missing menu bar screen")
            .visibleFrame();
        let width = f64::from(width);
        let left = (frame.mid().x - width / 2.0)
            .min(visible.max().x - width)
            .max(visible.min().x);
        // GPUI uses the top left of the primary screen. AppKit uses the bottom left.
        let primary = NSScreen::screens(mtm).objectAtIndex(0).frame();
        (left as f32, (primary.max().y - frame.min().y) as f32)
    }
}

impl Drop for Tray {
    fn drop(&mut self) {
        NSStatusBar::systemStatusBar().removeStatusItem(&self.item);
    }
}

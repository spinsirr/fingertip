mod bridge;
mod panel;
mod tray;

use gpui::{
    App, Application, Bounds, Global, WindowBackgroundAppearance, WindowBounds, WindowKind,
    WindowOptions, point, prelude::*, px, size,
};
use panel::Panel;
use tray::Tray;

impl Global for Tray {}

fn show(cx: &mut App) {
    if !cx.windows().is_empty() {
        return;
    }
    let width = 336.;
    let (x, y) = cx.global::<Tray>().origin(width);
    let bounds = Bounds::new(point(px(x), px(y)), size(px(width), px(344.)));
    cx.open_window(
        WindowOptions {
            window_bounds: Some(WindowBounds::Windowed(bounds)),
            titlebar: None,
            kind: WindowKind::PopUp,
            window_background: WindowBackgroundAppearance::Blurred,
            is_movable: false,
            is_resizable: false,
            is_minimizable: false,
            ..Default::default()
        },
        |window, cx| cx.new(|cx| Panel::new(window, cx)),
    )
    .expect("Cannot open the Fingertip menu");
}

fn toggle(cx: &mut App) {
    if let Some(panel) = cx.windows().first() {
        panel
            .update(cx, |_, window, _| window.remove_window())
            .expect("Close menu");
    } else {
        show(cx);
    }
}

fn main() {
    let app = Application::new();
    app.on_reopen(show);
    app.run(|cx| {
        let app = cx.to_async();
        cx.set_global(Tray::new(move || {
            if let Err(error) = app.update(toggle) {
                eprintln!("Cannot toggle the Fingertip menu: {error}");
            }
        }));
        show(cx);
    });
}

use crate::bridge::{self, Phone, Reply, Request, State};
use gpui::{Context, FocusHandle, KeyDownEvent, Window, div, prelude::*, px, rgb, rgba};
use objc2_foundation::NSLocale;
use std::process::Command;
use zeroize::{Zeroize, Zeroizing};

#[derive(PartialEq)]
enum Page {
    Status,
    Choose,
    Code,
    Address,
}

pub struct Panel {
    focus: FocusHandle,
    zh: bool,
    page: Page,
    reply: Option<Reply>,
    selected: Option<Phone>,
    code: Zeroizing<String>,
    address: String,
    busy: bool,
    message: Option<&'static str>,
}

impl Panel {
    pub fn new(window: &mut Window, cx: &mut Context<Self>) -> Self {
        let focus = cx.focus_handle();
        focus.focus(window);
        cx.observe_window_activation(window, |_, window, _| {
            if !window.is_window_active() {
                window.remove_window();
            }
        })
        .detach();
        let zh = NSLocale::preferredLanguages()
            .firstObject()
            .is_some_and(|s| s.to_string().starts_with("zh-Hans"));
        let mut panel = Self {
            focus,
            zh,
            page: Page::Status,
            reply: None,
            selected: None,
            code: Zeroizing::new(String::with_capacity(6)),
            address: String::new(),
            busy: false,
            message: None,
        };
        panel.request(Request::Status, cx);
        panel
    }

    fn tr(&self, en: &'static str, zh: &'static str) -> &'static str {
        if self.zh { zh } else { en }
    }

    fn request(&mut self, request: Request, cx: &mut Context<Self>) {
        if self.busy {
            return;
        }
        self.busy = true;
        self.message = None;
        let pairing = matches!(request, Request::Pair { .. });
        let choose = matches!(request, Request::Discover);
        let task = cx
            .background_executor()
            .spawn(async move { bridge::run(request) });
        cx.spawn(async move |view, cx| {
            let result = task.await;
            if let Err(error) = view.update(cx, |panel, cx| {
                panel.busy = false;
                match result {
                    Ok(reply) => panel.receive(reply, choose, pairing),
                    Err(error) => {
                        eprintln!("Cannot run the Fingertip helper: {error}");
                        panel.page = Page::Status;
                        panel.reply = None;
                        panel.message = Some(panel.tr(
                            "Check that Node.js is installed on this Mac.",
                            "请检查 Mac 上是否安装了 Node.js。",
                        ));
                    }
                }
                cx.notify();
            }) {
                // The owner can dismiss the menu while a connection check runs.
                if pairing {
                    eprintln!("Pairing finished after the menu closed: {error}");
                }
            }
        })
        .detach();
        cx.notify();
    }

    fn receive(&mut self, reply: Reply, choose: bool, pairing: bool) {
        let state = reply.state;
        if pairing && state != State::Paired {
            self.message = Some(match state {
                State::Refused => self.tr(
                    "Check the code on your phone. Get a new code if it expired.",
                    "请检查手机上的配对码。过期后请换码。",
                ),
                State::Unreachable => self.tr(
                    "Open Pair a computer on the phone and check Tailscale.",
                    "检查 Tailscale，在手机上点「配对电脑」。",
                ),
                State::Offline | State::Unavailable => self.tr(
                    "Connect Tailscale on this Mac first.",
                    "请先在 Mac 上连接 Tailscale。",
                ),
                _ => self.tr(
                    "Pairing failed. Check the phone before trying again.",
                    "配对失败。请先检查手机上的配对记录。",
                ),
            });
            return;
        }
        self.page = Page::Status;
        self.selected = None;
        if matches!(state, State::Unpaired) || (choose && state == State::Paired) {
            if reply.phones.len() == 1 {
                self.selected = reply.phones.first().cloned();
                self.page = Page::Code;
            } else {
                self.page = Page::Choose;
            }
        }
        self.reply = Some(reply);
    }

    fn start_pair(&mut self, cx: &mut Context<Self>) {
        if self.code.len() != 6 {
            return;
        }
        if let Some(phone) = self.selected.clone() {
            let code = std::mem::replace(&mut self.code, Zeroizing::new(String::with_capacity(6)));
            self.request(
                Request::Pair {
                    phone,
                    code,
                    replace: self.saved().is_some(),
                },
                cx,
            );
        }
    }

    fn saved(&self) -> Option<&Phone> {
        self.reply.as_ref()?.phone.as_ref()
    }

    fn key(&mut self, event: &KeyDownEvent, window: &mut Window, cx: &mut Context<Self>) {
        let key = event.keystroke.key.as_str();
        if key == "escape" || (event.keystroke.modifiers.platform && key == "w") {
            window.remove_window();
            return;
        }
        if self.busy || event.keystroke.modifiers.modified() || event.is_held {
            return;
        }
        match self.page {
            Page::Code => match key {
                "enter" => self.start_pair(cx),
                "backspace" => {
                    self.code.pop();
                }
                _ if self.code.len() < 6 && matches!(key.as_bytes(), [b'0'..=b'9']) => {
                    self.message = None;
                    self.code.push_str(key);
                }
                _ => return,
            },
            Page::Address => match key {
                "enter" => self.use_address(),
                "backspace" => {
                    self.address.pop();
                }
                _ if self.address.len() < 15 && matches!(key.as_bytes(), [b'0'..=b'9' | b'.']) => {
                    self.message = None;
                    self.address.push_str(key);
                }
                _ => return,
            },
            _ => return,
        }
        cx.notify();
    }

    fn use_address(&mut self) {
        let valid = self
            .address
            .parse::<std::net::Ipv4Addr>()
            .is_ok_and(|ip| matches!(ip.octets(), [100, 64..=127, _, _]));
        if !valid {
            self.message = Some(self.tr(
                "Enter a Tailscale IPv4 address.",
                "请输入 Tailscale IPv4 地址。",
            ));
            return;
        }
        self.message = None;
        self.selected = Some(Phone {
            name: "Android".into(),
            ip: self.address.clone(),
            id: None,
        });
        self.page = Page::Code;
    }

    fn button(
        &self,
        label: &'static str,
        primary: bool,
        enabled: bool,
        cx: &Context<Self>,
        action: impl Fn(&mut Self, &mut Context<Self>) + 'static,
    ) -> gpui::Stateful<gpui::Div> {
        div()
            .id(label)
            .w_full()
            .h(px(32.))
            .flex()
            .items_center()
            .px_2()
            .rounded_md()
            .when(primary, |b| {
                b.justify_center()
                    .bg(rgb(0x1667d9))
                    .text_color(rgb(0xffffff))
                    .font_weight(gpui::FontWeight::SEMIBOLD)
            })
            .when(!enabled, |b| b.opacity(0.46))
            .when(enabled, |b| {
                b.cursor_pointer()
                    .hover(|b| {
                        b.bg(if primary {
                            rgba(0x1058bdff)
                        } else {
                            rgba(0x5b75aa20)
                        })
                    })
                    .active(|b| b.opacity(0.7))
                    .on_click(cx.listener(move |s, _, _, cx| {
                        action(s, cx);
                        cx.notify();
                    }))
            })
            .child(label)
    }

    fn status(&self) -> (&'static str, &'static str, u32) {
        let tr = |en, zh| self.tr(en, zh);
        let green = 0x209a65;
        let orange = 0xc97010;
        let idle = 0x878f9d;
        if self.busy {
            return (
                tr("Checking", "检查中"),
                tr("Checking your connection…", "正在检查连接…"),
                idle,
            );
        }
        if self.page != Page::Status {
            return (tr("Pair phone", "待配对"), "", idle);
        }
        match self.reply.as_ref().map(|r| r.state) {
            Some(State::Ready) => (
                tr("Connected", "已连接"),
                tr(
                    "The phone responded. Manage access in Fingertip on your phone.",
                    "手机已响应。你可以在手机上管理访问权限。",
                ),
                green,
            ),
            Some(State::Paired) => (
                tr("Paired", "已配对"),
                tr(
                    "Pairing complete. Restart your MCP client to use this phone.",
                    "配对完成。请重启 MCP 客户端。",
                ),
                green,
            ),
            Some(State::Offline) => (
                tr("Offline", "已断开"),
                tr(
                    "Tailscale is disconnected on this Mac. Reconnect and check again.",
                    "Mac 上的 Tailscale 已断开。请重新连接。",
                ),
                orange,
            ),
            Some(State::Unavailable) => (
                tr("Unavailable", "无法检查"),
                tr(
                    "Cannot check Tailscale on this Mac. Open Tailscale or enter an address.",
                    "无法检查 Tailscale。请打开 Tailscale 或手动输入地址。",
                ),
                orange,
            ),
            Some(State::Unreachable) => (
                tr("No response", "无响应"),
                tr(
                    "Check Tailscale on the phone. Open Fingertip and start paired access.",
                    "检查手机上的 Tailscale，在 Fingertip 中开启已配对电脑的访问。",
                ),
                orange,
            ),
            Some(State::Refused) => (
                tr("Access denied", "访问被拒绝"),
                tr(
                    "Check this Mac in the paired computers on your phone.",
                    "请在手机的已配对电脑中检查这台 Mac。",
                ),
                orange,
            ),
            _ => (
                tr("Check failed", "检查失败"),
                tr(
                    "Check your connection and saved pairing.",
                    "检查连接和配对记录。",
                ),
                orange,
            ),
        }
    }
}

impl Render for Panel {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let tr = |en, zh| self.tr(en, zh);
        let (label, hint, color) = self.status();
        let sub = |s: &'static str| div().text_size(px(13.)).text_color(rgb(0x505769)).child(s);
        let mut body = div().flex().flex_col().flex_1().gap_2().min_h_0();
        if self.page != Page::Choose && self.page != Page::Address {
            let phone = self.selected.as_ref().or_else(|| self.saved());
            let name = phone
                .map(|p| p.name.replace('_', " "))
                .unwrap_or_else(|| tr("Android phone", "Android 手机").into());
            let subtitle = if self.selected.is_some() {
                phone.map(|p| p.ip.clone()).unwrap_or_default()
            } else if self.saved().is_some() {
                tr("Paired with this Mac", "已与这台 Mac 配对").into()
            } else {
                "Tailscale".into()
            };
            body = body.child(
                div()
                    .w_full()
                    .flex()
                    .gap_3()
                    .items_center()
                    .rounded_lg()
                    .bg(rgba(0xffffffb0))
                    .p_3()
                    .child(
                        div()
                            .w(px(15.))
                            .h(px(25.))
                            .border_2()
                            .border_color(rgb(0x404e69))
                            .rounded(px(4.))
                            .flex()
                            .items_end()
                            .justify_center()
                            .child(
                                div()
                                    .mb(px(2.))
                                    .w(px(5.))
                                    .h(px(2.))
                                    .rounded_full()
                                    .bg(rgb(0x404e69)),
                            ),
                    )
                    .child(
                        div()
                            .min_w_0()
                            .flex_1()
                            .child(
                                div()
                                    .truncate()
                                    .font_weight(gpui::FontWeight::SEMIBOLD)
                                    .child(name),
                            )
                            .child(
                                div()
                                    .text_size(px(12.))
                                    .text_color(rgb(0x525f72))
                                    .child(subtitle),
                            ),
                    ),
            );
        }
        if self.busy {
            body = body.child(sub(if self.page == Page::Code {
                tr("Pairing…", "正在配对…")
            } else {
                hint
            }));
        } else {
            match self.page {
                Page::Status => {
                    body = body
                        .child(sub(self.message.unwrap_or(hint)))
                        .child(div().flex_1());
                    let network = self
                        .reply
                        .as_ref()
                        .is_some_and(|r| matches!(r.state, State::Offline | State::Unavailable));
                    if network {
                        body = body.child(self.button(
                            tr("Open Tailscale", "打开 Tailscale"),
                            true,
                            true,
                            cx,
                            |s, _| {
                                if !Command::new("/usr/bin/open")
                                    .args(["-a", "Tailscale"])
                                    .status()
                                    .is_ok_and(|status| status.success())
                                {
                                    s.message = Some(
                                        s.tr("Could not open Tailscale.", "无法打开 Tailscale。"),
                                    );
                                }
                            },
                        ));
                    }
                    body = body.child(self.button(
                        tr("Check connection", "检查连接"),
                        !network,
                        true,
                        cx,
                        |s, cx| s.request(Request::Status, cx),
                    ));
                    if self
                        .reply
                        .as_ref()
                        .is_some_and(|r| r.state == State::Unavailable)
                    {
                        body = body.child(self.button(
                            tr("Enter phone address…", "手动输入地址…"),
                            false,
                            true,
                            cx,
                            |s, _| s.page = Page::Address,
                        ));
                    } else if !network {
                        body = body.child(self.button(
                            tr("Pair a phone…", "配对手机…"),
                            false,
                            true,
                            cx,
                            |s, cx| s.request(Request::Discover, cx),
                        ));
                    }
                }
                Page::Choose => {
                    let phones = &self.reply.as_ref().unwrap().phones;
                    body = body.child(sub(if phones.is_empty() {
                        tr(
                            "No Android phones found. Check Tailscale on both devices.",
                            "未发现 Android 手机。请检查两端的 Tailscale。",
                        )
                    } else {
                        tr(
                            "Select the phone that shows the code.",
                            "选择显示配对码的手机。",
                        )
                    }));
                    let mut list = div().id("phones").flex_1().overflow_y_scroll();
                    for (i, phone) in phones.iter().cloned().enumerate() {
                        list = list.child(
                            div()
                                .id(i)
                                .p_2()
                                .rounded_md()
                                .cursor_pointer()
                                .hover(|s| s.bg(rgba(0xffffffbb)))
                                .child(
                                    div()
                                        .truncate()
                                        .font_weight(gpui::FontWeight::SEMIBOLD)
                                        .child(phone.name.replace('_', " ")),
                                )
                                .child(div().text_size(px(12.)).child(phone.ip.clone()))
                                .on_click(cx.listener(move |s, _, _, cx| {
                                    s.selected = Some(phone.clone());
                                    s.page = Page::Code;
                                    cx.notify();
                                })),
                        );
                    }
                    body = body
                        .child(list)
                        .child(self.button(
                            tr("Enter phone address…", "手动输入地址…"),
                            false,
                            true,
                            cx,
                            |s, _| {
                                s.page = Page::Address;
                                s.address.clear()
                            },
                        ))
                        .child(self.button(
                            tr("Check connection", "检查连接"),
                            false,
                            true,
                            cx,
                            |s, cx| s.request(Request::Status, cx),
                        ));
                }
                Page::Address => {
                    body = body
                        .child(sub(self.message.unwrap_or(tr(
                            "Enter the Tailscale IPv4 address on your phone.",
                            "输入手机显示的 Tailscale IPv4 地址。",
                        ))))
                        .child(
                            div()
                                .p_2()
                                .rounded_md()
                                .bg(rgb(0xffffff))
                                .border_1()
                                .border_color(rgb(0x1667d9))
                                .child(format!("{}│", self.address)),
                        )
                        .child(self.button(tr("Continue", "继续"), true, true, cx, |s, _| {
                            s.use_address()
                        }))
                        .child(self.button(tr("Cancel", "取消"), false, true, cx, |s, cx| {
                            s.selected = None;
                            s.page = Page::Status;
                            s.request(Request::Status, cx)
                        }));
                }
                Page::Code => {
                    let mut fields = div().flex().gap_2().w_full();
                    for i in 0..6 {
                        fields = fields.child(
                            div()
                                .flex_1()
                                .h(px(36.))
                                .rounded_md()
                                .bg(rgb(0xffffff))
                                .border_1()
                                .border_color(rgb(if i == self.code.len() {
                                    0x1667d9
                                } else {
                                    0xcdd2de
                                }))
                                .flex()
                                .items_center()
                                .justify_center()
                                .text_size(px(21.))
                                .child(if i < self.code.len() { "•" } else { "" }),
                        );
                    }
                    body = body
                        .child(sub(self.message.unwrap_or(tr(
                            "Tap Pair a computer on your phone. Type the six digits here.",
                            "在手机上点「配对电脑」，在这里输入六位码。",
                        ))))
                        .child(fields)
                        .child(self.button(
                            if self.saved().is_some() {
                                tr("Replace saved pairing", "替换已保存的配对")
                            } else {
                                tr("Pair", "配对")
                            },
                            true,
                            self.code.len() == 6,
                            cx,
                            |s, cx| s.start_pair(cx),
                        ))
                        .child(self.button(
                            tr("Choose another phone…", "选择其他手机…"),
                            false,
                            true,
                            cx,
                            |s, _| {
                                s.page = Page::Choose;
                                s.selected = None;
                                s.code.zeroize();
                                s.message = None;
                            },
                        ));
                }
            }
        }
        div()
            .size_full()
            .flex()
            .flex_col()
            .gap_2()
            .px_4()
            .py_3()
            .bg(rgba(0xeff2fbe8))
            .text_color(rgb(0x202533))
            .text_size(px(14.))
            .line_height(px(19.))
            .track_focus(&self.focus)
            .on_key_down(cx.listener(Self::key))
            .child(
                div()
                    .flex()
                    .items_center()
                    .gap_2()
                    .h(px(27.))
                    .child(
                        div()
                            .flex_1()
                            .font_weight(gpui::FontWeight::SEMIBOLD)
                            .text_size(px(16.))
                            .child("Fingertip"),
                    )
                    .child(div().size(px(8.)).rounded_full().bg(rgb(color)))
                    .child(sub(label)),
            )
            .child(body)
            .child(div().h(px(1.)).bg(rgba(0x22314c1d)))
            .child(self.button(
                tr("Quit Fingertip", "退出 Fingertip"),
                false,
                true,
                cx,
                |_, cx| cx.quit(),
            ))
    }
}

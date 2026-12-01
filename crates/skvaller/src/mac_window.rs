//! The main window as macOS apps have it: closing it hides it and the app keeps
//! running, and a click on the Dock icon shows it again. Closed in full screen, it
//! leaves full screen first, as hidden there it would leave its space behind, empty.
//! In full screen it has no toolbar, which macOS would keep showing, opaque, above it.

use std::cell::Cell;
use std::sync::Arc;

use dioxus_native::prelude::use_hook;
use dioxus_native::use_window_event;
use dioxus_native::winit::event::WindowEvent;
use dioxus_native::winit::platform::macos::WindowExtMacOS;
use dioxus_native::winit::raw_window_handle::{HasWindowHandle, RawWindowHandle};
use dioxus_native::winit::window::Window;
use objc2::rc::Retained;
use objc2::runtime::{NSObject, NSObjectProtocol, ProtocolObject};
use objc2::{DefinedClass, MainThreadMarker, MainThreadOnly, define_class, msg_send, sel};
use objc2_app_kit::{
    NSApplication, NSApplicationDelegate, NSView, NSWindowDidExitFullScreenNotification,
    NSWindowWillEnterFullScreenNotification,
};
use objc2_foundation::{NSNotification, NSNotificationCenter};

/// Makes the app's delegate, which winit leaves to the app, and the window's close
/// button hide it; kept for the main window's life. The window leaves its close
/// requests to the app (`with_app_handles_close` in main.rs).
pub fn use_mac_window(window: &Arc<dyn Window>) {
    let delegate = use_hook(|| {
        let mtm = MainThreadMarker::new().expect("the UI runs on the main thread");
        let delegate = Delegate::new(mtm, Arc::clone(window));
        NSApplication::sharedApplication(mtm)
            .setDelegate(Some(ProtocolObject::from_ref(&*delegate)));
        observe_full_screen(&delegate, window);
        // The app holds its delegate weakly.
        delegate
    });
    use_window_event(move |event, _| {
        if matches!(event, WindowEvent::CloseRequested) {
            delegate.close();
        }
    });
}

/// Has `delegate` hear the window enter and leave full screen.
fn observe_full_screen(delegate: &Delegate, window: &Arc<dyn Window>) {
    let Ok(handle) = window.window_handle() else {
        tracing::warn!("the main window has no handle, so full screen keeps its toolbar");
        return;
    };
    let RawWindowHandle::AppKit(handle) = handle.as_raw() else {
        return;
    };
    // SAFETY: winit's AppKit handle points to the window's NSView, which lives as long
    // as the window, and this runs on the main thread.
    let view = unsafe { handle.ns_view.cast::<NSView>().as_ref() };
    let Some(ns_window) = view.window() else {
        return;
    };
    let center = NSNotificationCenter::defaultCenter();
    // SAFETY: the selectors are the delegate's own methods below, taking one
    // NSNotification, and the object is the window those notifications are about. The
    // delegate lives as long as the app, and AppKit forgets an observer that's freed.
    unsafe {
        center.addObserver_selector_name_object(
            delegate,
            sel!(windowWillEnterFullScreen:),
            Some(NSWindowWillEnterFullScreenNotification),
            Some(&ns_window),
        );
        center.addObserver_selector_name_object(
            delegate,
            sel!(windowDidExitFullScreen:),
            Some(NSWindowDidExitFullScreenNotification),
            Some(&ns_window),
        );
    }
}

struct Ivars {
    window: Arc<dyn Window>,
    /// Closed in full screen, to hide once out of it.
    hide_when_windowed: Cell<bool>,
}

define_class!(
    #[unsafe(super(NSObject))]
    #[thread_kind = MainThreadOnly]
    #[name = "SkvallerAppDelegate"]
    #[ivars = Ivars]
    struct Delegate;

    unsafe impl NSObjectProtocol for Delegate {}

    unsafe impl NSApplicationDelegate for Delegate {
        /// Shows the main window, though Settings may be showing: AppKit's
        /// `has_visible_windows` counts it.
        #[unsafe(method(applicationShouldHandleReopen:hasVisibleWindows:))]
        fn should_handle_reopen(&self, _app: &NSApplication, _has_visible_windows: bool) -> bool {
            let ivars = self.ivars();
            // Opened again while it leaves full screen: it stays.
            ivars.hide_when_windowed.set(false);
            if ivars.window.is_visible() == Some(false) {
                ivars.window.set_visible(true);
                ivars.window.focus_window();
            }
            // Let AppKit carry on as usual.
            true
        }

        /// Without it, macOS 14 and later log a warning once the app has a delegate.
        #[unsafe(method(applicationSupportsSecureRestorableState:))]
        fn supports_secure_restorable_state(&self, _app: &NSApplication) -> bool {
            true
        }
    }

    impl Delegate {
        /// The toolbar, which only makes the title bar as tall as the app's toolbars,
        /// goes: in full screen macOS keeps it showing, opaque, over the window's top.
        #[unsafe(method(windowWillEnterFullScreen:))]
        fn will_enter_full_screen(&self, _notification: &NSNotification) {
            self.ivars().window.set_unified_titlebar(false);
        }

        #[unsafe(method(windowDidExitFullScreen:))]
        fn did_exit_full_screen(&self, _notification: &NSNotification) {
            let ivars = self.ivars();
            ivars.window.set_unified_titlebar(true);
            if ivars.hide_when_windowed.replace(false) {
                ivars.window.set_visible(false);
            }
        }
    }
);

impl Delegate {
    fn new(mtm: MainThreadMarker, window: Arc<dyn Window>) -> Retained<Self> {
        let this = Self::alloc(mtm).set_ivars(Ivars {
            window,
            hide_when_windowed: Cell::new(false),
        });
        // SAFETY: NSObject's `init`, on a newly allocated object.
        unsafe { msg_send![super(this), init] }
    }

    /// Hides the window, out of full screen first: winit says it's out as the
    /// animation starts, `windowDidExitFullScreen:` comes once it ends.
    fn close(&self) {
        let ivars = self.ivars();
        if ivars.window.fullscreen().is_some() {
            ivars.hide_when_windowed.set(true);
            ivars.window.set_fullscreen(None);
        } else {
            ivars.window.set_visible(false);
        }
    }
}

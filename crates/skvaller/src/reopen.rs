//! Brings the main window back on a click on the app's Dock icon, as macOS apps do:
//! closing it only hides it (`with_hide_on_close` in main.rs), and the app keeps running.

use std::sync::Arc;

use dioxus_native::prelude::use_hook;
use dioxus_native::winit::window::Window;
use objc2::rc::Retained;
use objc2::runtime::{NSObject, NSObjectProtocol, ProtocolObject};
use objc2::{DefinedClass, MainThreadMarker, MainThreadOnly, define_class, msg_send};
use objc2_app_kit::{NSApplication, NSApplicationDelegate};

/// Makes the app's delegate, which winit leaves to the app, kept for the main window's
/// life.
pub fn use_reopen(window: &Arc<dyn Window>) {
    use_hook(|| {
        let mtm = MainThreadMarker::new().expect("the UI runs on the main thread");
        let delegate = Delegate::new(mtm, Arc::clone(window));
        NSApplication::sharedApplication(mtm)
            .setDelegate(Some(ProtocolObject::from_ref(&*delegate)));
        // The app holds its delegate weakly.
        delegate
    });
}

define_class!(
    #[unsafe(super(NSObject))]
    #[thread_kind = MainThreadOnly]
    #[name = "SkvallerAppDelegate"]
    #[ivars = Arc<dyn Window>]
    struct Delegate;

    unsafe impl NSObjectProtocol for Delegate {}

    unsafe impl NSApplicationDelegate for Delegate {
        /// Shows the main window, though Settings may be showing: AppKit's
        /// `has_visible_windows` counts it.
        #[unsafe(method(applicationShouldHandleReopen:hasVisibleWindows:))]
        fn should_handle_reopen(&self, _app: &NSApplication, _has_visible_windows: bool) -> bool {
            let window = self.ivars();
            if window.is_visible() == Some(false) {
                window.set_visible(true);
                window.focus_window();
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
);

impl Delegate {
    fn new(mtm: MainThreadMarker, window: Arc<dyn Window>) -> Retained<Self> {
        let this = Self::alloc(mtm).set_ivars(window);
        // SAFETY: NSObject's `init`, on a newly allocated object.
        unsafe { msg_send![super(this), init] }
    }
}

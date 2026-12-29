//! The question before macOS ends the process: a quit from the Dock, from a menu or by a logout.
//!
//! AppKit asks the delegate of the application with `applicationShouldTerminate:`. The delegate class
//! of GPUI 0.3.0 does not have this method, and GPUI has no other way to refuse a `terminate:`. So this
//! file adds the method to that class before GPUI starts. It changes no method that GPUI has.
//!
//! Look at this file for each upgrade of GPUI: the name of the class can change, and GPUI can get the
//! method. In both cases [`install`] writes a warning, and a quit from the Dock works with no question.

use std::ffi::CStr;
use std::panic::{self, AssertUnwindSafe};
use std::rc::Rc;

use gpui4s_shim_core as shim_core;
use gpui4s_shim_core::app::{OnTerminateReply, Terminate};
use objc2::encode::{Encode, Encoding, RefEncode};
use objc2::runtime::{AnyClass, AnyObject, Imp, Sel};
use objc2::{MainThreadMarker, sel};
use objc2_app_kit::{NSApplication, NSApplicationTerminateReply};

use crate::SHIM;

const DELEGATE_CLASS: &CStr = c"GPUIApplicationDelegate";

/// The type of the method for Objective-C: it returns `NSUInteger` (`Q`), and it gets the object, the
/// selector and an object.
const METHOD_TYPES: &CStr = c"Q@:@";
const _: () = assert!(matches!(
    <NSApplicationTerminateReply as Encode>::ENCODING,
    Encoding::ULongLong | Encoding::ULong
));
const _: () = assert!(matches!(AnyObject::ENCODING_REF, Encoding::Object));

type ShouldTerminate =
    extern "C-unwind" fn(*mut AnyObject, Sel, *mut AnyObject) -> NSApplicationTerminateReply;

/// AppKit calls it on the main thread, where the app runs. After a panic the process ends, because a
/// wrong "no" can stop a logout.
pub(crate) extern "C-unwind" fn should_terminate(
    _delegate: *mut AnyObject,
    _selector: Sel,
    _sender: *mut AnyObject,
) -> NSApplicationTerminateReply {
    let answer = panic::catch_unwind(AssertUnwindSafe(|| {
        SHIM.with_borrow(Clone::clone)
            .map_or(Terminate::Now, |shim| shim.should_terminate())
    }));
    match answer {
        Ok(Terminate::Later) => NSApplicationTerminateReply::TerminateLater,
        Ok(Terminate::Now) => NSApplicationTerminateReply::TerminateNow,
        Err(payload) => {
            shim_core::warn("The shim caught a Rust panic before the end of the process");
            // The payload of a panic can panic again when it is dropped, so do not drop it.
            std::mem::forget(payload);
            NSApplicationTerminateReply::TerminateNow
        }
    }
}

/// Adds the method to the delegate class of GPUI. Call it before GPUI starts.
pub(crate) fn install() {
    if !add_method() {
        shim_core::warn(
            "A quit from the Dock or a logout shows no question, because the delegate class of GPUI is \
             not as expected",
        );
    }
}

/// `false` means that the class does not exist, or that it has the method already.
fn add_method() -> bool {
    let Some(class) = AnyClass::get(DELEGATE_CLASS) else {
        return false;
    };
    let method: ShouldTerminate = should_terminate;
    // SAFETY: the function has the signature that `METHOD_TYPES` describes, which is the one of
    // `applicationShouldTerminate:`. An `Imp` is a function pointer with no signature. The class is
    // registered and lives as long as the process. `class_addMethod` replaces no method.
    unsafe {
        let method = std::mem::transmute::<ShouldTerminate, Imp>(method);
        objc2::ffi::class_addMethod(
            std::ptr::from_ref(class).cast_mut(),
            sel!(applicationShouldTerminate:),
            method,
            METHOD_TYPES.as_ptr(),
        )
        .as_bool()
    }
}

/// Tells AppKit the answer after `NSTerminateLater`.
pub(crate) fn reply() -> OnTerminateReply {
    Rc::new(|ends| match MainThreadMarker::new() {
        Some(main_thread) => {
            NSApplication::sharedApplication(main_thread).replyToApplicationShouldTerminate(ends);
        }
        None => shim_core::warn("Cannot answer AppKit: this is not the main thread"),
    })
}

#[cfg(test)]
mod tests {
    use objc2::{msg_send, rc::Retained};

    use super::*;

    /// It does not start AppKit. The class is global, and the test of `g4s_run` can add the method
    /// first. So this test looks at the function of the method, and not only at the first result.
    #[test]
    fn the_delegate_of_gpui_gets_the_method_and_ends_with_no_app() {
        let class = AnyClass::get(DELEGATE_CLASS).expect("GPUI registers its delegate class");

        add_method();

        let method = class
            .instance_method(sel!(applicationShouldTerminate:))
            .expect("the class has the method");
        let expected: ShouldTerminate = should_terminate;
        assert_eq!(method.implementation() as usize, expected as usize);
        // The class has the method now, so a second time changes nothing.
        assert!(!add_method());
        let answer: NSApplicationTerminateReply = unsafe {
            let delegate: Retained<AnyObject> = msg_send![class, new];
            msg_send![&*delegate, applicationShouldTerminate: std::ptr::null_mut::<AnyObject>()]
        };
        assert_eq!(answer, NSApplicationTerminateReply::TerminateNow);
    }
}

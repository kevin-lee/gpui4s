//! The state of the boundary and its status codes, with no browser type.

use std::cell::{Cell, RefCell};

/// The result of an exported function. The codes are the same as in `gpui4s-shim-c`. The code 4
/// (the window did not open) does not exist here, because `start` returns before that.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(i32)]
pub enum Status {
    /// The function completed.
    Ok = 0,
    /// A Rust panic occurred in an earlier call. The shim does not work after a panic.
    Panic = 1,
    /// `setCallbacks` was not called before this function.
    CallbacksNotSet = 2,
    /// An argument is not valid, for example a callback that is not a function.
    InvalidArgument = 3,
    /// `start` was called before. GPUI supports one window for each page.
    AlreadyStarted = 5,
    /// The batch of commands is not valid, and it changed nothing. `lastError` has the reason.
    BatchRejected = 6,
    /// `apply` was called before `start`.
    NotRunning = 7,
}

/// The state of the shim that the exported functions share. `F` is the type of the callbacks together.
pub struct Boundary<F> {
    panicked: Cell<bool>,
    started: Cell<bool>,
    callbacks: RefCell<Option<F>>,
}

impl<F: Clone> Boundary<F> {
    pub const fn new() -> Self {
        Self {
            panicked: Cell::new(false),
            started: Cell::new(false),
            callbacks: RefCell::new(None),
        }
    }

    /// Makes each later [`Boundary::call`] return the status of a panic.
    pub fn mark_panicked(&self) {
        self.panicked.set(true);
    }

    /// Runs `body` and gives its status. After a panic, it does not run `body`.
    pub fn call(&self, body: impl FnOnce() -> Result<(), Status>) -> i32 {
        if self.panicked.get() {
            return Status::Panic as i32;
        }
        match body() {
            Ok(()) => Status::Ok as i32,
            Err(status) => status as i32,
        }
    }

    /// Stores the callbacks. `None` means that the caller gave a value that is not a function.
    pub fn set_callbacks(&self, callbacks: Option<F>) -> Result<(), Status> {
        if self.started.get() {
            return Err(Status::AlreadyStarted);
        }
        let callbacks = callbacks.ok_or(Status::InvalidArgument)?;
        self.callbacks.replace(Some(callbacks));
        Ok(())
    }

    /// Gives the callbacks to a start of the app. Call [`Boundary::mark_started`] when the start is
    /// sure, so that a start with an error can be repeated.
    pub fn callbacks(&self) -> Result<F, Status> {
        if self.started.get() {
            return Err(Status::AlreadyStarted);
        }
        self.callbacks
            .borrow()
            .clone()
            .ok_or(Status::CallbacksNotSet)
    }

    /// Makes each later start an error.
    pub fn mark_started(&self) {
        self.started.set(true);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_status_codes_have_the_documented_values() {
        assert_eq!(
            [
                Status::Ok as i32,
                Status::Panic as i32,
                Status::CallbacksNotSet as i32,
                Status::InvalidArgument as i32,
                Status::AlreadyStarted as i32,
                Status::BatchRejected as i32,
                Status::NotRunning as i32,
            ],
            [0, 1, 2, 3, 5, 6, 7]
        );
    }

    #[test]
    fn call_gives_the_status_of_the_body() {
        let boundary = Boundary::<u8>::new();

        assert_eq!(boundary.call(|| Ok(())), 0);
        assert_eq!(boundary.call(|| Err(Status::InvalidArgument)), 3);
    }

    #[test]
    fn call_does_not_run_the_body_after_a_panic() {
        let boundary = Boundary::<u8>::new();
        let runs = Cell::new(0);
        boundary.mark_panicked();

        for _ in 0..2 {
            let status = boundary.call(|| {
                runs.set(runs.get() + 1);
                Ok(())
            });
            assert_eq!(status, 1);
        }

        assert_eq!(runs.get(), 0);
    }

    #[test]
    fn a_start_needs_the_callbacks() {
        let boundary = Boundary::new();
        assert_eq!(boundary.callbacks(), Err(Status::CallbacksNotSet));

        assert_eq!(boundary.set_callbacks(Some(7)), Ok(()));

        assert_eq!(boundary.callbacks(), Ok(7));
    }

    #[test]
    fn a_start_with_an_error_can_be_repeated_with_the_last_callbacks() {
        let boundary = Boundary::new();
        assert_eq!(boundary.set_callbacks(Some(7)), Ok(()));
        assert_eq!(boundary.callbacks(), Ok(7));
        assert_eq!(boundary.set_callbacks(Some(8)), Ok(()));

        assert_eq!(boundary.callbacks(), Ok(8));
        boundary.mark_started();
        assert_eq!(boundary.callbacks(), Err(Status::AlreadyStarted));
    }

    #[test]
    fn set_callbacks_rejects_a_value_that_is_not_a_function() {
        let boundary = Boundary::<u8>::new();

        assert_eq!(boundary.set_callbacks(None), Err(Status::InvalidArgument));
        assert_eq!(boundary.callbacks(), Err(Status::CallbacksNotSet));
    }

    #[test]
    fn set_callbacks_after_the_start_is_an_error() {
        let boundary = Boundary::new();
        assert_eq!(boundary.set_callbacks(Some(7)), Ok(()));
        boundary.mark_started();

        assert_eq!(boundary.set_callbacks(Some(8)), Err(Status::AlreadyStarted));
    }

    #[test]
    fn call_allows_a_nested_call() {
        // Scala can call the shim again from inside a callback.
        let boundary = Boundary::<u8>::new();

        let status = boundary.call(|| {
            assert_eq!(boundary.call(|| Err(Status::CallbacksNotSet)), 2);
            Ok(())
        });

        assert_eq!(status, 0);
    }
}

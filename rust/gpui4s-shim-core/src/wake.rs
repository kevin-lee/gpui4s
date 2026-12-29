//! How another thread asks the User Interface (UI) thread to call Scala.
//!
//! A [`WakeSignal`] is the only part of a running app that more than one thread uses. Several calls
//! of [`WakeSignal::wake`] become one wake when the UI thread did not handle the first one yet.
//!
//! No wake is lost: [`WakeSignal::next`] clears the mark before the UI thread reads the results. A
//! result that arrives after that sets the mark again.

use std::future::poll_fn;
use std::sync::{Mutex, MutexGuard, PoisonError};
use std::task::{Poll, Waker};

#[derive(Default)]
struct State {
    /// A thread called `wake`, and the UI thread did not handle it yet.
    pending: bool,
    ended: bool,
    /// Wakes the task that waits in `next`.
    waker: Option<Waker>,
}

/// Connects the threads that finish work with the UI thread.
#[derive(Default)]
pub struct WakeSignal {
    state: Mutex<State>,
}

impl WakeSignal {
    pub fn new() -> Self {
        Self::default()
    }

    /// Asks the UI thread to handle the finished work soon. Each thread can call it. It does not wait
    /// for the UI thread. It does nothing after [`WakeSignal::end`].
    pub fn wake(&self) {
        let mut state = self.lock();
        if !state.ended && !state.pending {
            state.pending = true;
            wake_task(&mut state);
        }
    }

    /// Ends the task that waits in [`WakeSignal::next`]. After this function returned, no thread
    /// uses the task any more. So the app can go away.
    pub fn end(&self) {
        let mut state = self.lock();
        state.ended = true;
        wake_task(&mut state);
    }

    /// Waits for a wake. It gives `false` when the app ended. Only one task can wait.
    pub async fn next(&self) -> bool {
        poll_fn(|cx| {
            let mut state = self.lock();
            if state.ended {
                Poll::Ready(false)
            } else if std::mem::take(&mut state.pending) {
                Poll::Ready(true)
            } else {
                state.waker = Some(cx.waker().clone());
                Poll::Pending
            }
        })
        .await
    }

    /// The state is valid after a panic too, because each change is one assignment.
    fn lock(&self) -> MutexGuard<'_, State> {
        self.state.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

/// The caller holds the lock during the call. GPUI only puts the task into a queue here, and does
/// not run it. Without the lock, `end` could return while another thread still uses the waker.
fn wake_task(state: &mut State) {
    if let Some(waker) = state.waker.take() {
        waker.wake();
    }
}

#[cfg(test)]
mod tests {
    use std::future::Future;
    use std::pin::pin;
    use std::sync::Arc;
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::task::{Context, Wake};

    use super::*;

    #[derive(Default)]
    struct CountingWaker(AtomicUsize);

    impl Wake for CountingWaker {
        fn wake(self: Arc<Self>) {
            self.0.fetch_add(1, Ordering::SeqCst);
        }
    }

    /// Polls a new `next` one time.
    fn poll(signal: &WakeSignal, waker: &Arc<CountingWaker>) -> Poll<bool> {
        pin!(signal.next()).poll(&mut Context::from_waker(&waker.clone().into()))
    }

    #[test]
    fn several_wakes_wake_the_task_one_time_and_become_one_wake() {
        let (signal, waker) = (WakeSignal::new(), Arc::new(CountingWaker::default()));
        assert_eq!(poll(&signal, &waker), Poll::Pending);

        std::thread::scope(|scope| {
            for _ in 0..8 {
                scope.spawn(|| (0..100).for_each(|_| signal.wake()));
            }
        });

        assert_eq!(waker.0.load(Ordering::SeqCst), 1);
        assert_eq!(poll(&signal, &waker), Poll::Ready(true));
        assert_eq!(poll(&signal, &waker), Poll::Pending);
    }

    #[test]
    fn a_wake_before_the_task_waits_is_not_lost() {
        let (signal, waker) = (WakeSignal::new(), Arc::new(CountingWaker::default()));

        signal.wake();

        assert_eq!(poll(&signal, &waker), Poll::Ready(true));
    }

    #[test]
    fn the_end_wakes_the_task_and_later_wakes_do_nothing() {
        let (signal, waker) = (WakeSignal::new(), Arc::new(CountingWaker::default()));
        assert_eq!(poll(&signal, &waker), Poll::Pending);

        signal.end();
        signal.wake();

        assert_eq!(waker.0.load(Ordering::SeqCst), 1);
        assert_eq!(poll(&signal, &waker), Poll::Ready(false));
    }
}

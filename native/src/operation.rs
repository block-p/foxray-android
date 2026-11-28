use std::{cell::RefCell, future::Future};
use tokio_util::sync::CancellationToken;

thread_local! {
    static CURRENT: RefCell<Option<CancellationToken>> = const { RefCell::new(None) };
}

pub fn with<T>(token: CancellationToken, run: impl FnOnce() -> T) -> T {
    CURRENT.with(|current| {
        struct Restore<'a>(
            &'a RefCell<Option<CancellationToken>>,
            Option<CancellationToken>,
        );
        impl Drop for Restore<'_> {
            fn drop(&mut self) {
                self.0.replace(self.1.take());
            }
        }
        let _restore = Restore(current, current.replace(Some(token)));
        run()
    })
}

pub fn is_cancelled() -> bool {
    CURRENT.with(|current| {
        current
            .borrow()
            .as_ref()
            .is_some_and(CancellationToken::is_cancelled)
    })
}

pub async fn until_cancelled<F: Future>(work: F) -> Option<F::Output> {
    let token = CURRENT.with(|current| current.borrow().clone());
    match token {
        Some(token) => tokio::select! {
            biased;
            _ = token.cancelled() => None,
            result = work => Some(result),
        },
        None => Some(work.await),
    }
}

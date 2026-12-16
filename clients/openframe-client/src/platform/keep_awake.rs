use std::marker::PhantomData;

use tracing::warn;
use windows::Win32::System::Power::{
    SetThreadExecutionState, ES_CONTINUOUS, ES_SYSTEM_REQUIRED, EXECUTION_STATE,
};

/// Keeps Windows from going to sleep while the thread that took it holds it.
pub struct KeepAwake(PhantomData<*const ()>);

impl KeepAwake {
    pub fn begin() -> Self {
        if unsafe { SetThreadExecutionState(ES_CONTINUOUS | ES_SYSTEM_REQUIRED) }
            == EXECUTION_STATE(0)
        {
            warn!("Windows did not take the keep-awake request; it may sleep during the update");
        }
        Self(PhantomData)
    }
}

impl Drop for KeepAwake {
    fn drop(&mut self) {
        unsafe { SetThreadExecutionState(ES_CONTINUOUS) };
    }
}

#[cfg(test)]
#[path = "keep_awake_tests.rs"]
mod tests;

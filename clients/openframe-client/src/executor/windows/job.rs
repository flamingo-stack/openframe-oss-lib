use core::ffi::c_void;

use anyhow::{Context, Result};
use windows::core::PCWSTR;
use windows::Win32::Foundation::{CloseHandle, HANDLE};
use windows::Win32::System::JobObjects::{
    AssignProcessToJobObject, CreateJobObjectW, JobObjectExtendedLimitInformation,
    SetInformationJobObject, TerminateJobObject, JOBOBJECT_BASIC_LIMIT_INFORMATION,
    JOBOBJECT_EXTENDED_LIMIT_INFORMATION, JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE,
};
use windows::Win32::System::Threading::{OpenProcess, PROCESS_SET_QUOTA, PROCESS_TERMINATE};

pub(crate) struct JobHandle(Option<HANDLE>);

impl JobHandle {
    fn create() -> windows::core::Result<HANDLE> {
        unsafe {
            let job = CreateJobObjectW(None, PCWSTR::null())?;
            let info = JOBOBJECT_EXTENDED_LIMIT_INFORMATION {
                BasicLimitInformation: JOBOBJECT_BASIC_LIMIT_INFORMATION {
                    LimitFlags: JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE,
                    ..Default::default()
                },
                ..Default::default()
            };
            if let Err(e) = SetInformationJobObject(
                job,
                JobObjectExtendedLimitInformation,
                &info as *const _ as *const c_void,
                core::mem::size_of::<JOBOBJECT_EXTENDED_LIMIT_INFORMATION>() as u32,
            ) {
                tracing::warn!(error = %e, "SetInformationJobObject(KILL_ON_JOB_CLOSE) failed; kill-on-close disabled");
            }
            Ok(job)
        }
    }

    pub(super) fn empty() -> Result<Self> {
        let job = Self::create().context("failed to create a job object")?;
        Ok(JobHandle(Some(job)))
    }

    pub(super) fn raw(&self) -> HANDLE {
        self.0.unwrap_or_default()
    }

    pub(super) fn for_pid(pid: u32) -> Self {
        if pid == 0 {
            return JobHandle(None);
        }
        let Ok(job) = Self::create() else {
            return JobHandle(None);
        };
        unsafe {
            match OpenProcess(PROCESS_TERMINATE | PROCESS_SET_QUOTA, false, pid) {
                Ok(process) => {
                    if let Err(e) = AssignProcessToJobObject(job, process) {
                        tracing::warn!(pid, error = %e, "AssignProcessToJobObject failed; process not in job (tree-kill degraded to single process)");
                    }
                    let _ = CloseHandle(process);
                }
                Err(e) => tracing::warn!(pid, error = %e, "OpenProcess for job assignment failed"),
            }
        }
        JobHandle(Some(job))
    }

    pub(crate) fn for_handle(process: HANDLE) -> Self {
        Self::attach(process).unwrap_or_else(|e| {
            tracing::warn!(error = %format!("{e:#}"), "Could not contain process in a job");
            Self(None)
        })
    }

    pub(super) fn attach(process: HANDLE) -> Result<Self> {
        let job = Self::empty()?;
        job.assign(process)?;
        Ok(job)
    }

    pub(super) fn assign(&self, process: HANDLE) -> Result<()> {
        let job = self.0.context("no process job")?;
        unsafe { AssignProcessToJobObject(job, process) }
            .context("could not put the process in its job")
    }

    pub(crate) fn terminate(&self) {
        if let Some(job) = self.0 {
            unsafe {
                let _ = TerminateJobObject(job, 1);
            }
        }
    }

    pub(super) fn try_terminate(&self) -> Result<()> {
        let job = self.0.context("script did not have a process job")?;
        unsafe { TerminateJobObject(job, 1) }.context("could not terminate the process job")
    }
}

impl Drop for JobHandle {
    fn drop(&mut self) {
        if let Some(job) = self.0 {
            unsafe {
                let _ = CloseHandle(job);
            }
        }
    }
}

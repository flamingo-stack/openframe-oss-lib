use std::sync::Arc;

use tokio::sync::Notify;

use super::{Begin, CommandHandler, Outcome};
use crate::models::{DeliveryRef, OsUpdatePolicyStateMessage, OS_UPDATE_POLICY_STATE_KIND};
use crate::services::os_updates::policy::OsUpdatePolicyService;

/// The delivery is DONE once the state is on disk; the OS updates report is woken to act on it and
/// tells the backend the state the agent holds. An agent that does not patch has nothing to act on:
/// its next report tells.
#[derive(Clone)]
pub struct OsUpdatePolicyStateHandler {
    policy: Arc<OsUpdatePolicyService>,
    report: Arc<Notify>,
    /// The agent patches the device.
    patching: bool,
}

impl OsUpdatePolicyStateHandler {
    pub fn new(policy: Arc<OsUpdatePolicyService>, report: Arc<Notify>, patching: bool) -> Self {
        Self {
            policy,
            report,
            patching,
        }
    }
}

impl CommandHandler for OsUpdatePolicyStateHandler {
    type Command = OsUpdatePolicyStateMessage;
    type Guard = ();

    const KIND: &'static str = OS_UPDATE_POLICY_STATE_KIND;
    const SEQUENCED: bool = true;

    fn subject(machine_id: &str) -> String {
        format!("machine.{}.{}", machine_id, OS_UPDATE_POLICY_STATE_KIND)
    }

    fn begin(&self, _command: &Self::Command) -> Begin<()> {
        Begin::Accepted(())
    }

    async fn run(
        &self,
        machine_id: &str,
        delivery: &DeliveryRef,
        command: Self::Command,
        _guard: (),
    ) -> Outcome {
        if delivery.sequence.is_none() {
            return Outcome::Failed("an OS update policy state without a sequence".to_string());
        }
        match self.policy.apply(machine_id, command.auto_update_by_policy) {
            Ok(changed) => {
                if changed && self.patching {
                    self.report.notify_one();
                }
                Outcome::Done
            }
            Err(e) => Outcome::Failed(format!("{e:#}")),
        }
    }
}

use std::process;

use tokio::runtime::Runtime;

use crate::doctor::Mode;

pub(super) fn run(json: bool, rt: &Runtime) -> ! {
    let report = rt.block_on(crate::doctor::run(Mode::Doctor));
    if json {
        println!("{}", report.to_json());
    } else {
        println!("{report}");
    }
    report.record();
    process::exit(i32::from(report.failed()));
}

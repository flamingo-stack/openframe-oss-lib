use std::process;

use tokio::runtime::Runtime;

use crate::doctor::Mode;

pub(super) fn run(rt: &Runtime) -> ! {
    let report = rt.block_on(crate::doctor::run(Mode::Doctor));
    println!("{report}");
    process::exit(i32::from(report.failed()));
}

use std::convert::Infallible;

use chrono::{TimeDelta, TimeZone};

use super::*;

const NOW: i64 = 1_796_000_000;

struct Walked {
    taken: Vec<usize>,
    pages: Vec<(i32, i32)>,
    complete: bool,
}

/// `ages[i]` is the age in hours of the i-th newest entry; `None` is an entry without a date.
fn walk(ages: &[Option<i64>], scan_limit: i32, keep: usize, oldest_hours: i64) -> Walked {
    let now = Utc.timestamp_opt(NOW, 0).unwrap();
    let mut pages = Vec::new();
    let mut taken = Vec::new();
    let complete = walk_history(
        ages.len() as i32,
        scan_limit,
        now - TimeDelta::hours(oldest_hours),
        |start, count| {
            pages.push((start, count));
            Ok::<_, Infallible>((start..start + count).map(|index| index as usize).collect())
        },
        |index| ages[*index].map(|hours| now - TimeDelta::hours(hours)),
        |index| {
            taken.push(index);
            Ok(taken.len() < keep)
        },
    )
    .unwrap();
    Walked {
        taken,
        pages,
        complete,
    }
}

#[test]
fn the_walk_stops_at_the_first_entry_older_than_the_window() {
    let walked = walk(&[Some(1), Some(2), Some(30), Some(3)], 5_000, 200, 24);

    assert_eq!(walked.taken, [0, 1]);
    assert!(walked.complete);
}

#[test]
fn an_entry_without_a_date_does_not_stop_the_walk() {
    let walked = walk(&[Some(1), None, Some(2), Some(30)], 5_000, 200, 24);

    assert_eq!(walked.taken, [0, 1, 2]);
    assert!(walked.complete);
}

#[test]
fn reaching_the_first_entry_is_complete() {
    let walked = walk(&[Some(1), Some(2)], 5_000, 200, 24);

    assert_eq!(walked.taken, [0, 1]);
    assert!(walked.complete);
}

#[test]
fn the_scan_limit_leaves_the_walk_incomplete() {
    let walked = walk(&[Some(1); 10], 4, 200, 24);

    assert_eq!(walked.taken, [0, 1, 2, 3]);
    assert!(!walked.complete);
}

#[test]
fn a_full_keep_leaves_the_walk_incomplete() {
    let walked = walk(&[Some(1); 10], 5_000, 3, 24);

    assert_eq!(walked.taken, [0, 1, 2]);
    assert!(!walked.complete);
}

#[test]
fn many_entries_inside_the_window_are_read_page_by_page_down_to_the_oldest() {
    let mut ages: Vec<Option<i64>> = (0..650).map(|index| Some(index / 10)).collect();
    ages.push(Some(24 * 91));

    let walked = walk(&ages, 5_000, usize::MAX, 24 * 90);

    assert_eq!(walked.taken.len(), 650);
    assert_eq!(walked.taken.last(), Some(&649));
    assert_eq!(walked.pages[..2], [(0, 100), (100, 100)]);
    assert_eq!(walked.pages.last(), Some(&(600, 51)));
    assert!(walked.complete);
}

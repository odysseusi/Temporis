//! 轻量日期：days since epoch，与 Python datetime.date 互转（无 chrono 依赖）。
#[derive(Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Debug)]
pub struct D(pub i64);
impl D {
    pub fn parse(s: &str) -> D { D(days_from_civil(s)) }
    pub fn iso(self) -> String { civil_from_days(self.0) }
    pub fn add(self, n: i64) -> D { D(self.0 + n) }
    /// Python date.weekday(): 周一=0 … 周日=6
    pub fn weekday(self) -> i64 { (self.0 + 3).rem_euclid(7) }
}

pub fn days_from_civil(s: &str) -> i64 {
    let p: Vec<i64> = s.split('-').filter_map(|x| x.parse().ok()).collect();
    if p.len() != 3 { return 0; }
    civil_to_days(p[0], p[1], p[2])
}
pub fn civil_to_days(y: i64, m: i64, d: i64) -> i64 {
    let y = y - if m <= 2 { 1 } else { 0 };
    let era = if y >= 0 { y } else { y - 399 } / 400;
    let yoe = y - era * 400;
    let mp = m + if m > 2 { -3 } else { 9 };
    let doy = (153 * mp + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146097 + doe - 719468
}
pub fn civil_from_days(z: i64) -> String {
    let z = z + 719468;
    let era = if z >= 0 { z } else { z - 146096 } / 146097;
    let doe = z - era * 146097;
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = mp + if mp < 10 { 3 } else { -9 };
    let y = y + if m <= 2 { 1 } else { 0 };
    format!("{:04}-{:02}-{:02}", y, m, d)
}

/// 系统本地日期（UTC+8，对齐生产 TZ=Asia/Shanghai 的 date.today()）。
pub fn today_d() -> D {
    use std::time::{SystemTime, UNIX_EPOCH};
    let secs = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64;
    D((secs + 8 * 3600).div_euclid(86400))
}

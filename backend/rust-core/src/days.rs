//! 轻量日期：days since epoch，与 Python datetime.date 互转（无 chrono 依赖）。
#[derive(Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Debug)]
pub struct D(pub i64);
impl D {
    pub fn parse(s: &str) -> D {
        D(days_from_civil(s))
    }
    pub fn iso(self) -> String {
        civil_from_days(self.0)
    }
    pub fn add(self, n: i64) -> D {
        D(self.0 + n)
    }
    /// Python date.weekday(): 周一=0 … 周日=6
    pub fn weekday(self) -> i64 {
        (self.0 + 3).rem_euclid(7)
    }
}

pub fn days_from_civil(s: &str) -> i64 {
    let p: Vec<i64> = s.split('-').filter_map(|x| x.parse().ok()).collect();
    if p.len() != 3 {
        return 0;
    }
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
    let secs = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap()
        .as_secs() as i64;
    D((secs + 8 * 3600).div_euclid(86400))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn civil_round_trip() {
        // 跨闰年、世纪边界的往返一致性（Howard Hinnant 算法核心契约）。
        for s in [
            "1970-01-01",
            "2000-02-29",
            "2024-02-29",
            "2026-12-15",
            "2030-09-01",
            "1900-03-01",
            "2100-02-28",
        ] {
            let z = days_from_civil(s);
            assert_eq!(civil_from_days(z), s, "往返失败: {s}");
        }
    }

    #[test]
    fn epoch_and_known_anchors() {
        assert_eq!(days_from_civil("1970-01-01"), 0);
        assert_eq!(civil_from_days(0), "1970-01-01");
        // 2000-02-29 与 2000-03-01 相差恰好 1 天（闰日被计入）。
        assert_eq!(
            days_from_civil("2000-03-01") - days_from_civil("2000-02-28"),
            2
        );
        // 1900 非闰年：02-28 → 03-01 只差 1 天。
        assert_eq!(
            days_from_civil("1900-03-01") - days_from_civil("1900-02-28"),
            1
        );
    }

    #[test]
    fn weekday_matches_python() {
        // Python date.weekday(): 周一=0 … 周日=6
        for (s, wd) in [
            ("2026-12-14", 0),
            ("2026-12-15", 1),
            ("2026-12-20", 6),
            ("1970-01-01", 3),
        ] {
            assert_eq!(D::parse(s).weekday(), wd, "weekday 不符: {s}");
        }
    }

    #[test]
    fn d_add_rolls_over_months() {
        assert_eq!(D::parse("2026-12-31").add(1).iso(), "2027-01-01");
        assert_eq!(D::parse("2024-02-28").add(1).iso(), "2024-02-29");
        assert_eq!(D::parse("2026-01-01").add(-1).iso(), "2025-12-31");
    }

    #[test]
    fn malformed_date_is_zero() {
        assert_eq!(days_from_civil("not-a-date"), 0);
        assert_eq!(days_from_civil("2026-xx-01"), 0); // 非数字段被 filter_map 丢弃 → len<3
        assert_eq!(days_from_civil("2026-01"), 0);
    }
}

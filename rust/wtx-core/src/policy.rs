//! Logika keputusan boost: parser `dumpsys`, pemilihan aplikasi yang aman ditutup,
//! pembuat skrip cache, dan aturan suhu. Semua murni, dapat diuji di host.

/// Nama paket Android yang aman dipakai di perintah shell (huruf, angka, `_`, `.`).
pub fn valid_pkg(s: &str) -> bool {
    !s.is_empty()
        && s.len() <= 255
        && s.contains('.') // paket Android wajib punya minimal dua segmen
        && !s.starts_with('.')
        && !s.ends_with('.')
        && !s.contains("..")
        && s.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'.')
}

/// Satu proses dari `dumpsys activity lru`: (paket, apakah berstatus cached).
fn parse_lru(text: &str) -> Vec<(String, bool)> {
    let mut out = Vec::new();
    for line in text.lines() {
        let Some(rest) = line.trim_start().strip_prefix('#') else { continue };
        let Some((idx, rest)) = rest.split_once(':') else { continue };
        if idx.is_empty() || !idx.bytes().all(|b| b.is_ascii_digit()) {
            continue;
        }
        let mut toks = rest.split_whitespace();
        let Some(state) = toks.next() else { continue };
        let cached = state.starts_with("cch") || state == "cached";
        // token "<pid>:<proses>/u<user>", mis. "15021:com.app:push/u0a319"
        for tok in toks {
            let Some((pid, tail)) = tok.split_once(':') else { continue };
            if pid.is_empty() || !pid.bytes().all(|b| b.is_ascii_digit()) {
                continue;
            }
            if let Some((proc_name, user)) = tail.rsplit_once('/') {
                if user.starts_with('u') {
                    let pkg = proc_name.split(':').next().unwrap_or("");
                    if valid_pkg(pkg) {
                        out.push((pkg.to_string(), cached));
                    }
                }
            }
            break;
        }
    }
    out
}

fn uniq(v: impl Iterator<Item = String>) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for s in v {
        if !out.contains(&s) {
            out.push(s);
        }
    }
    out
}

/// Paket yang SEMUA prosesnya cached (aman ditutup dari sisi status proses).
pub fn lru_cached(text: &str) -> Vec<String> {
    let all = parse_lru(text);
    let active: Vec<&String> = all.iter().filter(|(_, c)| !*c).map(|(p, _)| p).collect();
    uniq(all.iter().filter(|(p, c)| *c && !active.contains(&p)).map(|(p, _)| p.clone()))
}

/// Paket yang punya setidaknya satu proses tidak cached (tampil, foreground, perceptible, dll).
pub fn lru_active(text: &str) -> Vec<String> {
    uniq(parse_lru(text).into_iter().filter(|(_, c)| !*c).map(|(p, _)| p))
}

/// Paket yang menjalankan foreground service, dari `dumpsys activity services`.
pub fn fg_services(text: &str) -> Vec<String> {
    let mut cur: Option<String> = None;
    let mut out = Vec::new();
    for line in text.lines() {
        if let Some(i) = line.find("ServiceRecord{") {
            let mut it = line[i + "ServiceRecord{".len()..].split_whitespace();
            it.next(); // hash
            it.next(); // user
            cur = it.next().and_then(|c| c.split('/').next()).map(str::to_string);
        }
        if line.contains("isForeground=true") {
            if let Some(c) = &cur {
                if valid_pkg(c) {
                    out.push(c.clone());
                }
            }
        }
    }
    uniq(out.into_iter())
}

/// Memilih paket yang boleh di-force-stop. Daftar kosong bila apa pun tidak jelas.
pub fn select_force_close(
    cached: &[String],
    active: &[String],
    fg: &[String],
    recent: &[String],
    protected: &[String],
    limit: usize,
) -> Vec<String> {
    cached
        .iter()
        .filter(|p| {
            valid_pkg(p)
                && !active.contains(p)
                && !fg.contains(p)
                && !recent.contains(p)
                && !protected.contains(p)
        })
        .take(limit)
        .cloned()
        .collect()
}

/// UID paket dari `cmd package list packages -U`: "package:com.x uid:10123".
pub fn parse_uid(text: &str, pkg: &str) -> Option<u32> {
    let want = format!("package:{pkg}");
    text.lines().find_map(|l| {
        let mut it = l.split_whitespace();
        if it.next()? != want {
            return None;
        }
        it.find_map(|t| t.strip_prefix("uid:")?.split(',').next()?.parse().ok())
    })
}

const CACHE_TPL: &str = r#"T=0; for d in /storage/emulated/0/Android/data/*/cache; do [ -d "$d" ] || continue; p=${d%/cache}; p=${p##*/}; case " __SKIP__ " in *" $p "*) continue;; esac; s=$(du -sk "$d" 2>/dev/null | cut -f1); T=$((T+${s:-0})); rm -rf "$d"/* 2>/dev/null; done; echo $T"#;

/// Skrip shell yang menghapus cache penyimpanan bersama semua aplikasi kecuali [skip]
/// (game aktif + aplikasi dikecualikan). Mencetak total KB yang dibersihkan.
pub fn cache_script(skip: &[String]) -> String {
    let list: Vec<&str> = skip.iter().filter(|s| valid_pkg(s)).map(|s| s.as_str()).collect();
    CACHE_TPL.replace("__SKIP__", &list.join(" "))
}

/// Mode PERFORMA diturunkan bila suhu mencapai 45 °C.
pub fn should_throttle(temp_c: f32, mode: u8) -> bool {
    mode == 2 && temp_c >= 45.0
}

/// Fixed performance mode hanya bila suhu < 42 °C dan baterai >= 20% (negatif = baterai tidak diketahui).
pub fn fixed_perf_allowed(temp_c: f32, battery_pct: i32) -> bool {
    temp_c < 42.0 && (battery_pct < 0 || battery_pct >= 20)
}

#[cfg(test)]
mod tests {
    use super::*;

    const LRU: &str = "ACTIVITY MANAGER LRU PROCESSES (dumpsys activity lru)\n  Activities:\n\
  #45: fore   T/A/TOP  LCM  2345:com.game.x/u0a500 act:activities|recents\n\
  #44: vis    T/A/--   LCM  1111:com.maps.app/u0a200 act:activities\n\
  #30: prcp   F/S/--   LCM  3000:com.music.app:player/u0a300\n\
  #20: cch+10 CEM  ---/Z--  trm: 0 15021:com.shop.app:push/u0a319 (cch-empty)\n\
  #19: cch+11 CEM  ---/Z--  trm: 0 15030:com.shop.app/u0a319 (cch-empty)\n\
  #18: cch+12 CEM  ---/Z--  trm: 0 15040:com.social/u0a320 (cch-empty)\n\
  #17: cch+13 CEM  ---/Z--  trm: 0 15050:com.music.app/u0a300 (cch-empty)\n\
  #16: cch+14 CEM  ---/Z--  trm: 0 15060:system:evil;rm/u0a1\n";

    #[test]
    fn lru_parsing() {
        let cached = lru_cached(LRU);
        // com.music.app punya proses prcp, jadi TIDAK boleh dianggap cached
        assert_eq!(cached, vec!["com.shop.app", "com.social"]);
        let active = lru_active(LRU);
        assert!(active.contains(&"com.game.x".to_string()));
        assert!(active.contains(&"com.maps.app".to_string()));
        assert!(active.contains(&"com.music.app".to_string()));
    }

    #[test]
    fn unreadable_gives_nothing() {
        assert!(lru_cached("").is_empty());
        assert!(lru_cached("garbage\nnot a dump").is_empty());
    }

    #[test]
    fn fg_service_parsing() {
        let s = "  * ServiceRecord{3f1a2 u0 com.chat.app/.PushService}\n    isForeground=true foregroundId=1\n\
  * ServiceRecord{9ab u0 com.other/.Sync#1}\n    isForeground=false\n\
  * ServiceRecord{c0 u0 com.nav.app/.Loc}\n    isForeground=true\n";
        assert_eq!(fg_services(s), vec!["com.chat.app", "com.nav.app"]);
    }

    #[test]
    fn force_close_selection() {
        let s = |v: &[&str]| v.iter().map(|x| x.to_string()).collect::<Vec<_>>();
        let r = select_force_close(
            &s(&["a.one", "b.two", "c.three", "d.four", "e.five", "bad pkg"]),
            &s(&["b.two"]),
            &s(&["c.three"]),
            &s(&["d.four"]),
            &s(&["e.five"]),
            10,
        );
        assert_eq!(r, vec!["a.one"]);
        assert!(select_force_close(&[], &[], &[], &[], &[], 5).is_empty());
        assert_eq!(select_force_close(&s(&["a.a", "b.b", "c.c"]), &[], &[], &[], &[], 2).len(), 2);
    }

    #[test]
    fn uid() {
        let t = "package:com.a.b uid:10123\npackage:com.a.bc uid:10124\n";
        assert_eq!(parse_uid(t, "com.a.b"), Some(10123));
        assert_eq!(parse_uid(t, "com.a.bc"), Some(10124));
        assert_eq!(parse_uid(t, "com.zz"), None);
    }

    #[test]
    fn script_skips_and_sanitizes() {
        let sc = cache_script(&["com.game.x".into(), "evil; rm -rf /".into(), "com.wa".into()]);
        assert!(sc.contains("\" com.game.x com.wa \""));
        assert!(!sc.contains("evil"));
        assert!(!sc.contains("__SKIP__"));
        assert!(sc.ends_with("echo $T"));
    }

    #[test]
    fn thermal() {
        assert!(should_throttle(45.0, 2));
        assert!(!should_throttle(44.9, 2));
        assert!(!should_throttle(50.0, 1));
        assert!(fixed_perf_allowed(40.0, 80));
        assert!(!fixed_perf_allowed(42.0, 80));
        assert!(!fixed_perf_allowed(30.0, 10));
        assert!(fixed_perf_allowed(30.0, -1));
        assert!(!fixed_perf_allowed(f32::NAN, 80));
    }

    #[test]
    fn pkg_validation() {
        assert!(valid_pkg("com.a.b_c1"));
        assert!(!valid_pkg(""));
        assert!(!valid_pkg("a b"));
        assert!(!valid_pkg("a;b"));
        assert!(!valid_pkg(".a"));
        assert!(!valid_pkg("a..b"));
        assert!(!valid_pkg("system"));
        assert!(!valid_pkg("a."));
    }
}

//! Logika inti WTX tanpa dependensi: parser metrik dan SHA-256.
//! Semua fungsi murni sehingga bisa diuji di host (`cargo test`).

pub mod policy;

/// Hitungan jiffies CPU dari baris pertama `/proc/stat`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct CpuTimes {
    pub idle: u64,
    pub total: u64,
}

/// Parse baris agregat "cpu  user nice system idle iowait irq softirq steal ...".
pub fn parse_cpu_line(line: &str) -> Option<CpuTimes> {
    let mut it = line.split_whitespace();
    if it.next()? != "cpu" {
        return None;
    }
    let v: Vec<u64> = it.map_while(|x| x.parse().ok()).collect();
    if v.len() < 4 {
        return None;
    }
    let idle = v[3] + v.get(4).copied().unwrap_or(0);
    let total: u64 = v.iter().take(8).sum();
    Some(CpuTimes { idle, total })
}

/// Persentase CPU (0..=100) antara dua sampel; None bila tidak ada kemajuan waktu.
pub fn cpu_percent(prev: CpuTimes, cur: CpuTimes) -> Option<u8> {
    let dt = cur.total.checked_sub(prev.total)?;
    let di = cur.idle.checked_sub(prev.idle)?;
    if dt == 0 {
        return None;
    }
    Some((((dt.saturating_sub(di)) * 100) / dt).min(100) as u8)
}

/// FPS dari keluaran `dumpsys SurfaceFlinger --latency <layer>`.
/// Baris 1 = refresh period; berikutnya: desired, actual-present, frame-ready (ns).
/// Nilai 0 dan i64::MAX (9223372036854775807) adalah placeholder dan diabaikan.
pub fn fps_from_latency(text: &str) -> Option<f32> {
    let mut ts: Vec<i64> = text
        .lines()
        .skip(1)
        .filter_map(|l| l.split_whitespace().nth(1)?.parse::<i64>().ok())
        .filter(|&t| t > 0 && t != i64::MAX)
        .collect();
    if ts.len() < 10 {
        return None;
    }
    ts.sort_unstable();
    let span = ts[ts.len() - 1] - ts[0];
    if span <= 0 {
        return None;
    }
    Some((ts.len() - 1) as f32 * 1e9 / span as f32)
}

/// Frame time rata-rata dan persentil-99 (ms) dari timestamp present; berguna untuk stutter.
pub fn frame_time_stats(text: &str) -> Option<(f32, f32)> {
    let mut ts: Vec<i64> = text
        .lines()
        .skip(1)
        .filter_map(|l| l.split_whitespace().nth(1)?.parse::<i64>().ok())
        .filter(|&t| t > 0 && t != i64::MAX)
        .collect();
    if ts.len() < 10 {
        return None;
    }
    ts.sort_unstable();
    let mut d: Vec<f32> = ts.windows(2).map(|w| (w[1] - w[0]) as f32 / 1e6).collect();
    let avg = d.iter().sum::<f32>() / d.len() as f32;
    d.sort_by(|a, b| a.partial_cmp(b).unwrap());
    let p99 = d[((d.len() as f32 * 0.99) as usize).min(d.len() - 1)];
    Some((avg, p99))
}

/// (ping rata-rata ms, jitter ms, loss %) dari RTT sukses dan jumlah percobaan.
pub fn net_stats(rtts_ms: &[u32], attempts: u32) -> (Option<u32>, Option<u32>, u32) {
    if attempts == 0 {
        return (None, None, 0);
    }
    if rtts_ms.is_empty() {
        return (None, None, 100);
    }
    let avg = rtts_ms.iter().map(|&x| x as u64).sum::<u64>() / rtts_ms.len() as u64;
    let jitter = if rtts_ms.len() > 1 {
        let s: u64 = rtts_ms.windows(2).map(|w| (w[0] as i64 - w[1] as i64).unsigned_abs()).sum();
        s / (rtts_ms.len() as u64 - 1)
    } else {
        0
    };
    let ok = rtts_ms.len() as u32;
    let loss = attempts.saturating_sub(ok) * 100 / attempts;
    (Some(avg as u32), Some(jitter as u32), loss)
}

// ---------------- SHA-256 (FIPS 180-4) ----------------

const K: [u32; 64] = [
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
    0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
    0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
];

pub fn sha256(data: &[u8]) -> [u8; 32] {
    let mut h: [u32; 8] = [
        0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
    ];
    let mut msg = data.to_vec();
    msg.push(0x80);
    while msg.len() % 64 != 56 {
        msg.push(0);
    }
    msg.extend_from_slice(&((data.len() as u64) * 8).to_be_bytes());

    for chunk in msg.chunks_exact(64) {
        let mut w = [0u32; 64];
        for i in 0..16 {
            w[i] = u32::from_be_bytes([chunk[4 * i], chunk[4 * i + 1], chunk[4 * i + 2], chunk[4 * i + 3]]);
        }
        for i in 16..64 {
            let s0 = w[i - 15].rotate_right(7) ^ w[i - 15].rotate_right(18) ^ (w[i - 15] >> 3);
            let s1 = w[i - 2].rotate_right(17) ^ w[i - 2].rotate_right(19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16].wrapping_add(s0).wrapping_add(w[i - 7]).wrapping_add(s1);
        }
        let [mut a, mut b, mut c, mut d, mut e, mut f, mut g, mut hh] = h;
        for i in 0..64 {
            let s1 = e.rotate_right(6) ^ e.rotate_right(11) ^ e.rotate_right(25);
            let ch = (e & f) ^ (!e & g);
            let t1 = hh.wrapping_add(s1).wrapping_add(ch).wrapping_add(K[i]).wrapping_add(w[i]);
            let s0 = a.rotate_right(2) ^ a.rotate_right(13) ^ a.rotate_right(22);
            let maj = (a & b) ^ (a & c) ^ (b & c);
            let t2 = s0.wrapping_add(maj);
            hh = g;
            g = f;
            f = e;
            e = d.wrapping_add(t1);
            d = c;
            c = b;
            b = a;
            a = t1.wrapping_add(t2);
        }
        for (x, y) in h.iter_mut().zip([a, b, c, d, e, f, g, hh]) {
            *x = x.wrapping_add(y);
        }
    }
    let mut out = [0u8; 32];
    for (i, v) in h.iter().enumerate() {
        out[4 * i..4 * i + 4].copy_from_slice(&v.to_be_bytes());
    }
    out
}

pub fn sha256_hex(data: &[u8]) -> String {
    sha256(data).iter().map(|b| format!("{:02x}", b)).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sha256_known_vectors() {
        assert_eq!(sha256_hex(b""), "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assert_eq!(sha256_hex(b"abc"), "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assert_eq!(sha256_hex(br#"{"x":1}"#), "5041bf1f713df204784353e82f6a4a535931cb64f1f4b4a5aeaffcb720918b22");
        let long = vec![b'a'; 1_000_000];
        assert_eq!(sha256_hex(&long), "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0");
    }

    #[test]
    fn cpu_parse_and_percent() {
        let a = parse_cpu_line("cpu  100 0 100 700 100 0 0 0 0 0").unwrap();
        let b = parse_cpu_line("cpu  200 0 200 800 100 0 0 0 0 0").unwrap();
        assert_eq!(a, CpuTimes { idle: 800, total: 1000 });
        assert_eq!(cpu_percent(a, b), Some(66)); // dTotal=300, dIdle=100, dibulatkan ke bawah
        assert_eq!(cpu_percent(a, a), None);
        assert!(parse_cpu_line("cpu0 1 2 3 4").is_none());
        assert!(parse_cpu_line("cpu 1 2").is_none());
    }

    #[test]
    fn fps_60() {
        let mut s = String::from("16666666\n");
        for i in 0..61i64 {
            let t = 1_000_000_000 + i * 16_666_667;
            s.push_str(&format!("{} {} {}\n", t, t + 1, t + 2));
        }
        s.push_str("0 9223372036854775807 0\n");
        let fps = fps_from_latency(&s).unwrap();
        assert!((fps - 60.0).abs() < 0.1, "fps={fps}");
        let (avg, p99) = frame_time_stats(&s).unwrap();
        assert!((avg - 16.67).abs() < 0.05 && (p99 - 16.67).abs() < 0.05);
    }

    #[test]
    fn fps_insufficient() {
        assert!(fps_from_latency("16666666\n1 2 3\n").is_none());
        assert!(fps_from_latency("").is_none());
    }

    #[test]
    fn net() {
        assert_eq!(net_stats(&[20, 30, 20, 30, 20], 5), (Some(24), Some(10), 0));
        assert_eq!(net_stats(&[20, 40], 5), (Some(30), Some(20), 60));
        assert_eq!(net_stats(&[], 5), (None, None, 100));
        assert_eq!(net_stats(&[25], 1), (Some(25), Some(0), 0));
    }
}

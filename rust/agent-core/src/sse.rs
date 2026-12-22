//! Pembaca Server-Sent Events inkremental. Aman terhadap potongan di tengah baris/karakter UTF-8,
//! mendukung akhir baris \n, \r\n, dan \r.

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SseEvent {
    pub event: String,
    pub data: String,
}

#[derive(Default)]
pub struct SseParser {
    buf: Vec<u8>,
    event: String,
    data: Vec<String>,
}

impl SseParser {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn feed(&mut self, bytes: &[u8]) -> Vec<SseEvent> {
        self.buf.extend_from_slice(bytes);
        let mut out = Vec::new();
        let mut start = 0;
        loop {
            let mut found = None;
            let mut i = start;
            while i < self.buf.len() {
                match self.buf[i] {
                    b'\n' => {
                        found = Some((i, 1));
                        break;
                    }
                    b'\r' => {
                        if i + 1 < self.buf.len() {
                            found = Some((i, if self.buf[i + 1] == b'\n' { 2 } else { 1 }));
                        }
                        break; // '\r' di ujung buffer: tunggu byte berikutnya
                    }
                    _ => i += 1,
                }
            }
            let Some((end, skip)) = found else { break };
            let line = String::from_utf8_lossy(&self.buf[start..end]).into_owned();
            start = end + skip;
            self.line(&line, &mut out);
        }
        self.buf.drain(..start);
        out
    }

    /// Akhir stream: proses sisa baris dan kirim event yang tertunda.
    pub fn finish(&mut self) -> Vec<SseEvent> {
        let mut out = Vec::new();
        if !self.buf.is_empty() {
            let line = String::from_utf8_lossy(&self.buf).trim_end_matches('\r').to_string();
            self.buf.clear();
            self.line(&line, &mut out);
        }
        self.dispatch(&mut out);
        out
    }

    fn line(&mut self, line: &str, out: &mut Vec<SseEvent>) {
        if line.is_empty() {
            self.dispatch(out);
        } else if line.starts_with(':') {
            // komentar / keep-alive
        } else {
            let (field, value) = match line.split_once(':') {
                Some((f, v)) => (f, v.strip_prefix(' ').unwrap_or(v)),
                None => (line, ""),
            };
            match field {
                "event" => self.event = value.to_string(),
                "data" => self.data.push(value.to_string()),
                _ => {}
            }
        }
    }

    fn dispatch(&mut self, out: &mut Vec<SseEvent>) {
        if !self.data.is_empty() {
            out.push(SseEvent { event: std::mem::take(&mut self.event), data: self.data.join("\n") });
        } else {
            self.event.clear();
        }
        self.data.clear();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ev(e: &str, d: &str) -> SseEvent {
        SseEvent { event: e.into(), data: d.into() }
    }

    #[test]
    fn basic_and_multiline() {
        let mut p = SseParser::new();
        let r = p.feed(b"event: a\ndata: 1\ndata: 2\n\n: ping\n\ndata: x\n\n");
        assert_eq!(r, vec![ev("a", "1\n2"), ev("", "x")]);
    }

    #[test]
    fn crlf_cr_and_split_everywhere() {
        let raw = "data: h\u{e9}llo \u{1F600}\r\n\r\ndata: b\r\rdata: c\n\n";
        let whole = SseParser::new().feed(raw.as_bytes());
        assert_eq!(whole, vec![ev("", "h\u{e9}llo \u{1F600}"), ev("", "b"), ev("", "c")]);
        // satu byte per panggilan (memotong karakter UTF-8 multi-byte dan \r\n)
        let mut p = SseParser::new();
        let mut got = Vec::new();
        for b in raw.as_bytes() {
            got.extend(p.feed(&[*b]));
        }
        got.extend(p.finish());
        assert_eq!(got, whole);
    }

    #[test]
    fn finish_flushes_unterminated() {
        let mut p = SseParser::new();
        assert!(p.feed(b"data: tail").is_empty());
        assert_eq!(p.finish(), vec![ev("", "tail")]);
    }
}

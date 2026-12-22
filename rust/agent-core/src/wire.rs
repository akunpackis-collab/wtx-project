//! Pengodean event ke baris teks (dipisah tab) untuk jembatan JNI.
//! Format: tipe\tfield\t... \n ; di dalam field, \\ \t \n \r di-escape.

use crate::decode::Event;
use crate::json;

fn esc(s: &str, o: &mut String) {
    for c in s.chars() {
        match c {
            '\\' => o.push_str("\\\\"),
            '\t' => o.push_str("\\t"),
            '\n' => o.push_str("\\n"),
            '\r' => o.push_str("\\r"),
            c => o.push(c),
        }
    }
}

pub fn encode(events: &[Event]) -> String {
    let mut o = String::new();
    for e in events {
        match e {
            Event::Text(t) => {
                o.push_str("T\t");
                esc(t, &mut o);
            }
            Event::Reasoning(t) => {
                o.push_str("R\t");
                esc(t, &mut o);
            }
            Event::ToolStart { index, id, name } => {
                o.push_str(&format!("S\t{index}\t"));
                esc(id, &mut o);
                o.push('\t');
                esc(name, &mut o);
            }
            Event::ToolArgs { index, frag } => {
                o.push_str(&format!("A\t{index}\t"));
                esc(frag, &mut o);
            }
            Event::Done(r) => {
                o.push_str("D\t");
                esc(r, &mut o);
            }
            Event::Usage { input, output } => o.push_str(&format!("U\t{input}\t{output}")),
            Event::Error(m) => {
                o.push_str("E\t");
                esc(m, &mut o);
            }
        }
        o.push('\n');
    }
    o
}

/// Ambil pesan galat dari badan respons HTTP non-2xx (OpenAI/Anthropic/Gemini/lainnya).
pub fn extract_error(body: &str) -> String {
    let body = body.trim();
    if let Ok(v) = json::parse(body) {
        let candidates = [
            v.get("error").and_then(|e| e.str_at("message")),
            v.get("error").and_then(|e| e.as_str()),
            v.str_at("message"),
            v.str_at("detail"),
            v.idx(0).and_then(|x| x.get("error")).and_then(|e| e.str_at("message")), // Gemini kadang membungkus array
        ];
        for c in candidates.into_iter().flatten() {
            if !c.is_empty() {
                return c.chars().take(500).collect();
            }
        }
    }
    body.chars().take(300).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn encode_escapes() {
        let s = encode(&[
            Event::Text("a\tb\nc\\".into()),
            Event::ToolStart { index: 2, id: "i".into(), name: "n".into() },
            Event::Usage { input: 1, output: 2 },
            Event::Done("stop".into()),
        ]);
        assert_eq!(s, "T\ta\\tb\\nc\\\\\nS\t2\ti\tn\nU\t1\t2\nD\tstop\n");
        assert_eq!(s.lines().count(), 4, "tidak boleh ada baris mentah di dalam field");
    }

    #[test]
    fn error_extraction() {
        assert_eq!(extract_error(r#"{"error":{"message":"Invalid key","type":"x"}}"#), "Invalid key");
        assert_eq!(extract_error(r#"{"error":"nope"}"#), "nope");
        assert_eq!(extract_error(r#"{"detail":"Not Found"}"#), "Not Found");
        assert_eq!(extract_error(r#"[{"error":{"message":"gem"}}]"#), "gem");
        assert_eq!(extract_error("<html>502</html>"), "<html>502</html>");
    }
}

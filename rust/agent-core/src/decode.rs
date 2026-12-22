//! Dekoder stream untuk tiga protokol, menghasilkan event seragam.

use crate::json::{self, Value};
use crate::sse::SseParser;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Kind {
    OpenAi = 0,
    Anthropic = 1,
    Gemini = 2,
}

impl Kind {
    pub fn from_i32(n: i32) -> Kind {
        match n {
            1 => Kind::Anthropic,
            2 => Kind::Gemini,
            _ => Kind::OpenAi,
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub enum Event {
    Text(String),
    Reasoning(String),
    ToolStart { index: u32, id: String, name: String },
    ToolArgs { index: u32, frag: String },
    Done(String),
    Usage { input: u64, output: u64 },
    Error(String),
}

pub struct Decoder {
    kind: Kind,
    sse: SseParser,
    gemini_calls: u32,
    last_openai_index: u32,
    openai_tool_started: bool,
    done_sent: bool,
}

impl Decoder {
    pub fn new(kind: Kind) -> Self {
        Decoder { kind, sse: SseParser::new(), gemini_calls: 0, last_openai_index: 0, openai_tool_started: false, done_sent: false }
    }

    pub fn feed(&mut self, bytes: &[u8]) -> Vec<Event> {
        let evs = self.sse.feed(bytes);
        let mut out = Vec::new();
        for e in evs {
            self.handle(&e.event, &e.data, &mut out);
        }
        out
    }

    pub fn finish(&mut self) -> Vec<Event> {
        let evs = self.sse.finish();
        let mut out = Vec::new();
        for e in evs {
            self.handle(&e.event, &e.data, &mut out);
        }
        out
    }

    fn handle(&mut self, event: &str, data: &str, out: &mut Vec<Event>) {
        let data = data.trim();
        if data.is_empty() {
            return;
        }
        if data == "[DONE]" {
            if !self.done_sent {
                self.done_sent = true;
                out.push(Event::Done("stop".into()));
            }
            return;
        }
        let v = match json::parse(data) {
            Ok(v) => v,
            Err(_) => return, // potongan tak valid diabaikan, stream tetap jalan
        };
        if let Some(err) = v.get("error") {
            let msg = err.str_at("message").or_else(|| err.as_str()).unwrap_or("error dari server");
            out.push(Event::Error(msg.to_string()));
            return;
        }
        match self.kind {
            Kind::OpenAi => self.openai(&v, out),
            Kind::Anthropic => self.anthropic(event, &v, out),
            Kind::Gemini => self.gemini(&v, out),
        }
    }

    fn openai(&mut self, v: &Value, out: &mut Vec<Event>) {
        if let Some(u) = v.get("usage").filter(|u| !u.is_null()) {
            let i = u.get("prompt_tokens").and_then(|x| x.as_u64()).unwrap_or(0);
            let o = u.get("completion_tokens").and_then(|x| x.as_u64()).unwrap_or(0);
            out.push(Event::Usage { input: i, output: o });
        }
        let Some(choice) = v.get("choices").and_then(|c| c.idx(0)) else { return };
        if let Some(d) = choice.get("delta") {
            for key in ["reasoning_content", "reasoning"] {
                if let Some(t) = d.str_at(key).filter(|t| !t.is_empty()) {
                    out.push(Event::Reasoning(t.to_string()));
                    break;
                }
            }
            if let Some(t) = d.str_at("content").filter(|t| !t.is_empty()) {
                out.push(Event::Text(t.to_string()));
            }
            if let Some(calls) = d.get("tool_calls").and_then(|c| c.as_arr()) {
                for c in calls {
                    let index = c.get("index").and_then(|x| x.as_u64()).map(|x| x as u32);
                    let func = c.get("function");
                    let id = c.str_at("id").unwrap_or("");
                    let name = func.and_then(|f| f.str_at("name")).unwrap_or("");
                    // Beberapa server tidak mengirim index: id baru berarti panggilan baru.
                    let index = match index {
                        Some(i) => i,
                        None if !id.is_empty() || !name.is_empty() => {
                            if self.openai_tool_started { self.last_openai_index + 1 } else { 0 }
                        }
                        None => self.last_openai_index,
                    };
                    if !id.is_empty() || !name.is_empty() {
                        out.push(Event::ToolStart { index, id: id.to_string(), name: name.to_string() });
                        self.last_openai_index = index;
                        self.openai_tool_started = true;
                    }
                    if let Some(a) = func.and_then(|f| f.str_at("arguments")).filter(|a| !a.is_empty()) {
                        out.push(Event::ToolArgs { index, frag: a.to_string() });
                    }
                }
            }
        }
        if let Some(r) = choice.str_at("finish_reason") {
            if !self.done_sent {
                self.done_sent = true;
                out.push(Event::Done(r.to_string()));
            }
        }
    }

    fn anthropic(&mut self, event: &str, v: &Value, out: &mut Vec<Event>) {
        let ty = v.str_at("type").unwrap_or(event);
        match ty {
            "message_start" => {
                if let Some(u) = v.get("message").and_then(|m| m.get("usage")) {
                    let i = u.get("input_tokens").and_then(|x| x.as_u64()).unwrap_or(0);
                    let o = u.get("output_tokens").and_then(|x| x.as_u64()).unwrap_or(0);
                    out.push(Event::Usage { input: i, output: o });
                }
            }
            "content_block_start" => {
                let index = v.get("index").and_then(|x| x.as_u64()).unwrap_or(0) as u32;
                if let Some(b) = v.get("content_block") {
                    if b.str_at("type") == Some("tool_use") {
                        out.push(Event::ToolStart {
                            index,
                            id: b.str_at("id").unwrap_or("").to_string(),
                            name: b.str_at("name").unwrap_or("").to_string(),
                        });
                    }
                }
            }
            "content_block_delta" => {
                let index = v.get("index").and_then(|x| x.as_u64()).unwrap_or(0) as u32;
                if let Some(d) = v.get("delta") {
                    match d.str_at("type") {
                        Some("text_delta") => {
                            if let Some(t) = d.str_at("text").filter(|t| !t.is_empty()) {
                                out.push(Event::Text(t.to_string()));
                            }
                        }
                        Some("thinking_delta") => {
                            if let Some(t) = d.str_at("thinking").filter(|t| !t.is_empty()) {
                                out.push(Event::Reasoning(t.to_string()));
                            }
                        }
                        Some("input_json_delta") => {
                            if let Some(t) = d.str_at("partial_json").filter(|t| !t.is_empty()) {
                                out.push(Event::ToolArgs { index, frag: t.to_string() });
                            }
                        }
                        _ => {}
                    }
                }
            }
            "message_delta" => {
                if let Some(u) = v.get("usage") {
                    let o = u.get("output_tokens").and_then(|x| x.as_u64()).unwrap_or(0);
                    let i = u.get("input_tokens").and_then(|x| x.as_u64()).unwrap_or(0);
                    out.push(Event::Usage { input: i, output: o });
                }
                if let Some(r) = v.get("delta").and_then(|d| d.str_at("stop_reason")) {
                    self.done_sent = true;
                    out.push(Event::Done(r.to_string()));
                }
            }
            "message_stop" => {
                if !self.done_sent {
                    self.done_sent = true;
                    out.push(Event::Done("end_turn".into()));
                }
            }
            "error" => {
                let m = v.get("error").and_then(|e| e.str_at("message")).unwrap_or("error dari server");
                out.push(Event::Error(m.to_string()));
            }
            _ => {}
        }
    }

    fn gemini(&mut self, v: &Value, out: &mut Vec<Event>) {
        if let Some(u) = v.get("usageMetadata") {
            let i = u.get("promptTokenCount").and_then(|x| x.as_u64()).unwrap_or(0);
            let o = u.get("candidatesTokenCount").and_then(|x| x.as_u64()).unwrap_or(0);
            out.push(Event::Usage { input: i, output: o });
        }
        let Some(c) = v.get("candidates").and_then(|c| c.idx(0)) else { return };
        let mut had_call = false;
        if let Some(parts) = c.get("content").and_then(|c| c.get("parts")).and_then(|p| p.as_arr()) {
            for p in parts {
                if let Some(fc) = p.get("functionCall") {
                    let index = self.gemini_calls;
                    self.gemini_calls += 1;
                    had_call = true;
                    let name = fc.str_at("name").unwrap_or("").to_string();
                    let args = fc.get("args").map(|a| a.to_json()).unwrap_or_else(|| "{}".into());
                    out.push(Event::ToolStart { index, id: format!("call_{index}"), name });
                    out.push(Event::ToolArgs { index, frag: args });
                } else if let Some(t) = p.str_at("text").filter(|t| !t.is_empty()) {
                    if p.get("thought").map(|t| *t == Value::Bool(true)).unwrap_or(false) {
                        out.push(Event::Reasoning(t.to_string()));
                    } else {
                        out.push(Event::Text(t.to_string()));
                    }
                }
            }
        }
        if let Some(r) = c.str_at("finishReason") {
            if !self.done_sent {
                self.done_sent = true;
                let reason = if had_call || self.gemini_calls > 0 { "tool_calls".to_string() } else { r.to_lowercase() };
                out.push(Event::Done(reason));
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn run(kind: Kind, s: &str) -> Vec<Event> {
        let mut d = Decoder::new(kind);
        let mut e = d.feed(s.as_bytes());
        e.extend(d.finish());
        e
    }

    fn run_bytewise(kind: Kind, s: &str) -> Vec<Event> {
        let mut d = Decoder::new(kind);
        let mut e = Vec::new();
        for b in s.as_bytes() {
            e.extend(d.feed(&[*b]));
        }
        e.extend(d.finish());
        e
    }

    const OPENAI: &str = concat!(
        "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\",\"content\":\"\"}}]}\n\n",
        "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"hm\"}}]}\n\n",
        "data: {\"choices\":[{\"delta\":{\"content\":\"Halo \\u00e9\"}}]}\n\n",
        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c1\",\"function\":{\"name\":\"calculator\",\"arguments\":\"\"}}]}}]}\n\n",
        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"{\\\"expr\\\"\"}}]}}]}\n\n",
        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\":\\\"1+1\\\"}\"}}]}}]}\n\n",
        "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}\n\n",
        "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5}}\n\n",
        "data: [DONE]\n\n",
    );

    #[test]
    fn openai_stream() {
        let e = run(Kind::OpenAi, OPENAI);
        assert_eq!(e[0], Event::Reasoning("hm".into()));
        assert_eq!(e[1], Event::Text("Halo é".into()));
        assert_eq!(e[2], Event::ToolStart { index: 0, id: "c1".into(), name: "calculator".into() });
        assert_eq!(e[3], Event::ToolArgs { index: 0, frag: "{\"expr\"".into() });
        assert_eq!(e[4], Event::ToolArgs { index: 0, frag: ":\"1+1\"}".into() });
        assert_eq!(e[5], Event::Done("tool_calls".into()));
        assert_eq!(e[6], Event::Usage { input: 10, output: 5 });
        assert_eq!(e.len(), 7, "[DONE] setelah finish_reason tidak boleh menggandakan Done: {e:?}");
    }

    #[test]
    fn openai_without_index_and_error() {
        let s = concat!(
            "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"id\":\"a\",\"function\":{\"name\":\"x\",\"arguments\":\"{}\"}}]}}]}\n\n",
            "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"id\":\"b\",\"function\":{\"name\":\"y\",\"arguments\":\"{}\"}}]}}]}\n\n",
        );
        let e = run(Kind::OpenAi, s);
        assert_eq!(e[0], Event::ToolStart { index: 0, id: "a".into(), name: "x".into() });
        assert_eq!(e[2], Event::ToolStart { index: 1, id: "b".into(), name: "y".into() });
        let e = run(Kind::OpenAi, "data: {\"error\":{\"message\":\"kuota habis\"}}\n\n");
        assert_eq!(e, vec![Event::Error("kuota habis".into())]);
    }

    const ANTHROPIC: &str = concat!(
        "event: message_start\ndata: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":12,\"output_tokens\":1}}}\n\n",
        "event: content_block_start\ndata: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\n\n",
        "event: ping\ndata: {\"type\":\"ping\"}\n\n",
        "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"pikir\"}}\n\n",
        "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Hai\"}}\n\n",
        "event: content_block_start\ndata: {\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"tu1\",\"name\":\"get_current_time\",\"input\":{}}}\n\n",
        "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"tz\\\":\"}}\n\n",
        "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"\\\"UTC\\\"}\"}}\n\n",
        "event: message_delta\ndata: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"},\"usage\":{\"output_tokens\":30}}\n\n",
        "event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n",
    );

    #[test]
    fn anthropic_stream() {
        let e = run(Kind::Anthropic, ANTHROPIC);
        assert_eq!(e[0], Event::Usage { input: 12, output: 1 });
        assert_eq!(e[1], Event::Reasoning("pikir".into()));
        assert_eq!(e[2], Event::Text("Hai".into()));
        assert_eq!(e[3], Event::ToolStart { index: 1, id: "tu1".into(), name: "get_current_time".into() });
        assert_eq!(e[4], Event::ToolArgs { index: 1, frag: "{\"tz\":".into() });
        assert_eq!(e[5], Event::ToolArgs { index: 1, frag: "\"UTC\"}".into() });
        assert_eq!(e[6], Event::Usage { input: 0, output: 30 });
        assert_eq!(e[7], Event::Done("tool_use".into()));
        assert_eq!(e.len(), 8);
        let e = run(Kind::Anthropic, "event: error\ndata: {\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Overloaded\"}}\n\n");
        assert_eq!(e, vec![Event::Error("Overloaded".into())]);
    }

    const GEMINI: &str = concat!(
        "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Ha\"}],\"role\":\"model\"}}]}\n\n",
        "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"mikir\",\"thought\":true}]}}]}\n\n",
        "data: {\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"calculator\",\"args\":{\"expr\":\"2*3\"}}}]},\"finishReason\":\"STOP\"}],\"usageMetadata\":{\"promptTokenCount\":7,\"candidatesTokenCount\":3}}\n\n",
    );

    #[test]
    fn gemini_stream() {
        let e = run(Kind::Gemini, GEMINI);
        assert_eq!(e[0], Event::Text("Ha".into()));
        assert_eq!(e[1], Event::Reasoning("mikir".into()));
        assert_eq!(e[2], Event::Usage { input: 7, output: 3 });
        assert_eq!(e[3], Event::ToolStart { index: 0, id: "call_0".into(), name: "calculator".into() });
        assert_eq!(e[4], Event::ToolArgs { index: 0, frag: "{\"expr\":\"2*3\"}".into() });
        assert_eq!(e[5], Event::Done("tool_calls".into()));
        assert_eq!(e.len(), 6);
    }

    #[test]
    fn gemini_plain_stop_is_lowercase() {
        let e = run(Kind::Gemini, "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"ok\"}]},\"finishReason\":\"STOP\"}]}\n\n");
        assert_eq!(e, vec![Event::Text("ok".into()), Event::Done("stop".into())]);
    }

    #[test]
    fn bytewise_equals_whole_for_all_protocols() {
        for (k, s) in [(Kind::OpenAi, OPENAI), (Kind::Anthropic, ANTHROPIC), (Kind::Gemini, GEMINI)] {
            assert_eq!(run(k, s), run_bytewise(k, s));
        }
    }

    #[test]
    fn invalid_json_chunk_is_skipped() {
        let e = run(Kind::OpenAi, "data: {rusak\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\n");
        assert_eq!(e, vec![Event::Text("ok".into())]);
    }
}

//! Inti WTX AI Agent: tanpa dependensi, murni, dan diuji di host.
//! - json: parser/serializer JSON ringan
//! - sse: pembaca Server-Sent Events inkremental (tahan potongan data di batas byte)
//! - decode: dekoder stream OpenAI-compatible, Anthropic, dan Gemini menjadi event seragam
//! - calc: kalkulator ekspresi untuk tool agent
//! - wire: pengodean event ke teks untuk jembatan JNI

pub mod calc;
pub mod decode;
pub mod json;
pub mod sse;
pub mod wire;

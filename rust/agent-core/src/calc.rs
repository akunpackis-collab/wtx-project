//! Kalkulator ekspresi: + - * / % ^, unary minus, kurung, fungsi, konstanta.

pub fn eval(src: &str) -> Result<f64, String> {
    if src.len() > 500 {
        return Err("ekspresi terlalu panjang".into());
    }
    let mut p = Parser { s: src.as_bytes(), i: 0, depth: 0 };
    let v = p.expr()?;
    p.ws();
    if p.i < p.s.len() {
        return Err(format!("karakter tak terduga '{}'", p.s[p.i] as char));
    }
    if v.is_finite() {
        Ok(v)
    } else {
        Err("hasil tidak terdefinisi atau tak hingga".into())
    }
}

pub fn format(v: f64) -> String {
    if v.fract() == 0.0 && v.abs() < 1e15 {
        format!("{}", v as i64)
    } else {
        let s = format!("{:.10}", v);
        let s = s.trim_end_matches('0').trim_end_matches('.');
        s.to_string()
    }
}

/// Evaluasi dan format; pesan galat dikembalikan sebagai Err.
pub fn run(src: &str) -> Result<String, String> {
    eval(src).map(format)
}

struct Parser<'a> {
    s: &'a [u8],
    i: usize,
    depth: u32,
}

impl<'a> Parser<'a> {
    fn ws(&mut self) {
        while self.i < self.s.len() && self.s[self.i].is_ascii_whitespace() {
            self.i += 1;
        }
    }
    fn peek(&mut self) -> Option<u8> {
        self.ws();
        self.s.get(self.i).copied()
    }

    fn expr(&mut self) -> Result<f64, String> {
        let mut v = self.term()?;
        while let Some(c) = self.peek() {
            match c {
                b'+' => {
                    self.i += 1;
                    v += self.term()?;
                }
                b'-' => {
                    self.i += 1;
                    v -= self.term()?;
                }
                _ => break,
            }
        }
        Ok(v)
    }

    fn term(&mut self) -> Result<f64, String> {
        let mut v = self.unary()?;
        while let Some(c) = self.peek() {
            match c {
                b'*' => {
                    self.i += 1;
                    v *= self.unary()?;
                }
                b'/' => {
                    self.i += 1;
                    let d = self.unary()?;
                    if d == 0.0 {
                        return Err("pembagian dengan nol".into());
                    }
                    v /= d;
                }
                b'%' => {
                    self.i += 1;
                    let d = self.unary()?;
                    if d == 0.0 {
                        return Err("modulo dengan nol".into());
                    }
                    v %= d;
                }
                _ => break,
            }
        }
        Ok(v)
    }

    fn unary(&mut self) -> Result<f64, String> {
        match self.peek() {
            Some(b'-') => {
                self.i += 1;
                Ok(-self.unary()?)
            }
            Some(b'+') => {
                self.i += 1;
                self.unary()
            }
            _ => self.power(),
        }
    }

    fn power(&mut self) -> Result<f64, String> {
        let base = self.atom()?;
        if self.peek() == Some(b'^') {
            self.i += 1;
            let e = self.unary()?; // asosiatif kanan, mendukung 2^-1
            return Ok(base.powf(e));
        }
        Ok(base)
    }

    fn atom(&mut self) -> Result<f64, String> {
        self.depth += 1;
        if self.depth > 100 {
            return Err("ekspresi terlalu bersarang".into());
        }
        let r = self.atom_inner();
        self.depth -= 1;
        r
    }

    fn atom_inner(&mut self) -> Result<f64, String> {
        match self.peek() {
            None => Err("ekspresi berakhir tiba-tiba".into()),
            Some(b'(') => {
                self.i += 1;
                let v = self.expr()?;
                if self.peek() != Some(b')') {
                    return Err("kurung tutup hilang".into());
                }
                self.i += 1;
                Ok(v)
            }
            Some(c) if c.is_ascii_digit() || c == b'.' => {
                let st = self.i;
                while self.i < self.s.len() && (self.s[self.i].is_ascii_digit() || self.s[self.i] == b'.') {
                    self.i += 1;
                }
                // notasi ilmiah: 1e5, 2.5E-3
                if self.i < self.s.len() && (self.s[self.i] == b'e' || self.s[self.i] == b'E') {
                    let save = self.i;
                    self.i += 1;
                    if self.i < self.s.len() && (self.s[self.i] == b'+' || self.s[self.i] == b'-') {
                        self.i += 1;
                    }
                    if self.i < self.s.len() && self.s[self.i].is_ascii_digit() {
                        while self.i < self.s.len() && self.s[self.i].is_ascii_digit() {
                            self.i += 1;
                        }
                    } else {
                        self.i = save;
                    }
                }
                std::str::from_utf8(&self.s[st..self.i])
                    .unwrap()
                    .parse::<f64>()
                    .map_err(|_| "angka tidak valid".to_string())
            }
            Some(c) if c.is_ascii_alphabetic() => {
                let st = self.i;
                while self.i < self.s.len() && (self.s[self.i].is_ascii_alphanumeric() || self.s[self.i] == b'_') {
                    self.i += 1;
                }
                let name = std::str::from_utf8(&self.s[st..self.i]).unwrap().to_ascii_lowercase();
                if self.peek() == Some(b'(') {
                    self.i += 1;
                    let mut args = Vec::new();
                    if self.peek() == Some(b')') {
                        self.i += 1;
                    } else {
                        loop {
                            args.push(self.expr()?);
                            match self.peek() {
                                Some(b',') => self.i += 1,
                                Some(b')') => {
                                    self.i += 1;
                                    break;
                                }
                                _ => return Err("kurung tutup hilang".into()),
                            }
                        }
                    }
                    return call(&name, &args);
                }
                match name.as_str() {
                    "pi" => Ok(std::f64::consts::PI),
                    "e" => Ok(std::f64::consts::E),
                    _ => Err(format!("nama tidak dikenal '{name}'")),
                }
            }
            Some(c) => Err(format!("karakter tak terduga '{}'", c as char)),
        }
    }
}

fn call(name: &str, a: &[f64]) -> Result<f64, String> {
    let one = |f: fn(f64) -> f64| -> Result<f64, String> {
        if a.len() == 1 { Ok(f(a[0])) } else { Err(format!("{name} butuh 1 argumen")) }
    };
    match name {
        "sqrt" => {
            if a.len() == 1 && a[0] < 0.0 {
                Err("akar bilangan negatif".into())
            } else {
                one(f64::sqrt)
            }
        }
        "abs" => one(f64::abs),
        "sin" => one(f64::sin),
        "cos" => one(f64::cos),
        "tan" => one(f64::tan),
        "ln" => one(f64::ln),
        "log" => one(f64::log10),
        "exp" => one(f64::exp),
        "floor" => one(f64::floor),
        "ceil" => one(f64::ceil),
        "round" => one(f64::round),
        "min" if !a.is_empty() => Ok(a.iter().cloned().fold(f64::INFINITY, f64::min)),
        "max" if !a.is_empty() => Ok(a.iter().cloned().fold(f64::NEG_INFINITY, f64::max)),
        "pow" if a.len() == 2 => Ok(a[0].powf(a[1])),
        _ => Err(format!("fungsi tidak dikenal atau argumen salah: {name}")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ok(s: &str) -> String {
        run(s).unwrap_or_else(|e| panic!("{s}: {e}"))
    }

    #[test]
    fn arithmetic_and_precedence() {
        assert_eq!(ok("1+2*3"), "7");
        assert_eq!(ok("(1+2)*3"), "9");
        assert_eq!(ok("-2^2"), "-4");
        assert_eq!(ok("2^3^2"), "512");
        assert_eq!(ok("2^-1"), "0.5");
        assert_eq!(ok("10 % 3"), "1");
        assert_eq!(ok("7/2"), "3.5");
        assert_eq!(ok("1e3+2.5E-1"), "1000.25");
    }

    #[test]
    fn functions_and_constants() {
        assert_eq!(ok("sqrt(16)+abs(-3)"), "7");
        assert_eq!(ok("max(1,5,3)-min(4,2)"), "3");
        assert_eq!(ok("pow(2,10)"), "1024");
        assert_eq!(ok("round(pi*100)"), "314");
        assert_eq!(ok("floor(2.9)+ceil(2.1)"), "5");
        assert_eq!(ok("log(1000)"), "3");
    }

    #[test]
    fn errors() {
        for bad in ["1/0", "5%0", "sqrt(-1)", "1+", "(1", "foo", "2 $ 3", "ln(0)", "", "sin()", "1 2"] {
            assert!(run(bad).is_err(), "harus gagal: {bad}");
        }
        assert!(run(&"(".repeat(500)).is_err());
        assert!(run(&"1+".repeat(300)).is_err()); // panjang > 500
    }
}

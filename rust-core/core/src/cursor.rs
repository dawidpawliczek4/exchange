pub struct Cursor<'a> {
    buf: &'a [u8],
}

impl<'a> Cursor<'a> {
    pub fn new(buf: &'a [u8]) -> Self {
        Cursor { buf }
    }

    pub fn read_u64(&mut self) -> u64 {
        let num = u64::from_be_bytes((&self.buf[0..8]).try_into().unwrap());
        self.buf = &self.buf[8..];
        num
    }

    pub fn read_u32(&mut self) -> u32 {
        let num = u32::from_be_bytes((&self.buf[0..4]).try_into().unwrap());
        self.buf = &self.buf[4..];
        num
    }

    pub fn read_u8(&mut self) -> u8 {
        let b = self.buf[0];
        self.buf = &self.buf[1..];
        b
    }

    pub fn read_n_u8(&mut self, n: usize) -> &'a [u8] {
        let b = &self.buf[0..n];
        self.buf = &self.buf[n..];
        b
    }

    pub fn remaining(&self) -> usize {
        self.buf.len()
    }
}

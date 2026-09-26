use crc32fast;

pub fn decode_first_place(data: &[u8]) -> Result<String, String> {
    if data.len() < 8 {
        return Err("Header is not here".into());
    }

    let len = u32::from_be_bytes([data[0], data[1], data[2], data[3]]) as usize;
    if data.len() < 8 + len {
        return Err("Expected data length is not what len says".into());
    }

    let payload: &[u8] = &data[8..8+len];

    let crc = u32::from_be_bytes([data[4], data[5], data[6], data[7]]);

    if crc32fast::hash(payload) != crc {
        return Err("CRC does not match".into());
    }

    let mut cursor = Cursor::new(payload);

    let tag = cursor.read_u8();
    let (kind, expected_len) = match tag {
        0 => ("cancel", 33),
        1 => ("place", 51),
        2 => ("deposit", 34),
        t => return Err(format!("Unknown message tag: {t}")),
    };

    if payload.len() != expected_len {
        return Err(format!(
            "{kind}: expected {expected_len} bytes, got {}",
            payload.len()
        ));
    }

    let mut s = String::new();


    let kafka_offset = cursor.read_u64();
    s.push_str(&format!("Kafka offset: {}; ", kafka_offset));

    let ts = cursor.read_u64();
    let ts = jiff::Timestamp::from_millisecond(ts as i64).map_err(|e| e.to_string())?;
    s.push_str(&format!("Timestamp: {ts}; "));

    match tag {
        0 => {
            let order_id = cursor.read_u64();
            s.push_str(&format!("Order ID: {order_id}; "));

            let user_id = cursor.read_u64();
            s.push_str(&format!("User ID: {user_id}; "));
        },
        1 => {
            let order_id = cursor.read_u64();
            s.push_str(&format!("Order ID: {order_id}; "));

            let user_id = cursor.read_u64();
            s.push_str(&format!("User ID: {user_id}; "));

            let side = cursor.read_u8();
            let side = if side == 0 { "SELL" } else { "BUY"};
            s.push_str(&format!("Side: {side}; "));

            let price = cursor.read_u64();
            s.push_str(&format!("Price: {price}; "));

            let market = cursor.read_u8();
            let market = if market == 0 { "FALSE" } else { "TRUE" };
            s.push_str(&format!("Market: {market}; "));

            let quantity = cursor.read_u64();
            s.push_str(&format!("Quantity: {quantity}; "));
        },
        2 => {
            let user_id = cursor.read_u64();
            s.push_str(&format!("User ID: {user_id}; "));

            let asset = cursor.read_u8();
            let asset = if asset == 0 { "QUOTE" } else { "BASE" };
            s.push_str(&format!("Asset: {asset}; "));

            let quantity = cursor.read_u64();
            s.push_str(&format!("Quantity: {quantity}; "));
        }
        _ => {
            return Err("not possible".into());
        }
    }

    Ok(s)
}

struct Cursor<'a>{
    buf: &'a [u8],
}

impl<'a> Cursor<'a> {
    fn new(buf: &'a [u8]) -> Self {
        Cursor { buf }
    }

    fn read_u64(&mut self) -> u64 {
        let num = u64::from_be_bytes((&self.buf[0..8]).try_into().unwrap());
        self.buf = &self.buf[8..];
        num
    }

    fn read_u8(&mut self) -> u8 {
        let b = self.buf[0];
        self.buf = &self.buf[1..];
        b
    }
}
use super::{Asset, OrderId, Side, UserId};

// place   (type 0, 27 B): [1 type][8 userId][1 side][8 price][1 market][8 qty]
// cancel  (type 1, 17 B): [1 type][8 userId][8 id]
// deposit (type 2, 18 B): [1 type][8 userId][1 asset][8 qty]
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum OrderCommand {
    Place {
        user_id: UserId,
        side: Side,
        price: i64,
        market: bool,
        quantity: i64,
    },
    Cancel {
        user_id: UserId,
        id: OrderId,
    },
    Deposit {
        user_id: UserId,
        asset: Asset,
        quantity: i64,
    },
}

pub const TYPE_PLACE: u8 = 0;
pub const TYPE_CANCEL: u8 = 1;
pub const TYPE_DEPOSIT: u8 = 2;
pub const PLACE_SIZE: usize = 1 + 8 + 1 + 8 + 1 + 8;
pub const CANCEL_SIZE: usize = 1 + 8 + 8;
pub const DEPOSIT_SIZE: usize = 1 + 8 + 1 + 8;

fn put_i64(out: &mut Vec<u8>, v: i64) {
    out.extend_from_slice(&v.to_be_bytes());
}

pub fn encode(cmd: &OrderCommand) -> Vec<u8> {
    let mut out = Vec::with_capacity(PLACE_SIZE);
    encode_into(cmd, &mut out);
    out
}

pub fn encode_into(cmd: &OrderCommand, out: &mut Vec<u8>) {
    match *cmd {
        OrderCommand::Place {
            user_id,
            side,
            price,
            market,
            quantity,
        } => {
            out.push(TYPE_PLACE);
            put_i64(out, user_id.0);
            out.push(side.to_wire());
            put_i64(out, price);
            out.push(market as u8);
            put_i64(out, quantity);
        }
        OrderCommand::Cancel { user_id, id } => {
            out.push(TYPE_CANCEL);
            put_i64(out, user_id.0);
            put_i64(out, id.0);
        }
        OrderCommand::Deposit {
            user_id,
            asset,
            quantity,
        } => {
            out.push(TYPE_DEPOSIT);
            put_i64(out, user_id.0);
            out.push(asset.to_wire());
            put_i64(out, quantity);
        }
    }
}

#[derive(Debug, PartialEq, Eq)]
pub enum DecodeError {
    TooShort { need: usize, got: usize },
    UnknownType { what: &'static str, value: u8 },
}

fn i64_at(bytes: &[u8], at: usize) -> Result<i64, DecodeError> {
    let slice = bytes.get(at..at + 8).ok_or(DecodeError::TooShort {
        need: at + 8,
        got: bytes.len(),
    })?;
    Ok(i64::from_be_bytes(
        slice.try_into().expect("get(at..at + 8) returns 8 bytes"),
    ))
}

fn u8_at(bytes: &[u8], at: usize) -> Result<u8, DecodeError> {
    bytes.get(at).copied().ok_or(DecodeError::TooShort {
        need: at + 1,
        got: bytes.len(),
    })
}

pub fn decode(bytes: &[u8]) -> Result<OrderCommand, DecodeError> {
    match u8_at(bytes, 0)? {
        TYPE_PLACE => Ok(OrderCommand::Place {
            user_id: UserId(i64_at(bytes, 1)?),
            side: Side::from_wire(u8_at(bytes, 9)?),
            price: i64_at(bytes, 10)?,
            market: u8_at(bytes, 18)? == 1,
            quantity: i64_at(bytes, 19)?,
        }),
        TYPE_CANCEL => Ok(OrderCommand::Cancel {
            user_id: UserId(i64_at(bytes, 1)?),
            id: OrderId(i64_at(bytes, 9)?),
        }),
        TYPE_DEPOSIT => Ok(OrderCommand::Deposit {
            user_id: UserId(i64_at(bytes, 1)?),
            asset: Asset::from_wire(u8_at(bytes, 9)?),
            quantity: i64_at(bytes, 10)?,
        }),
        value => Err(DecodeError::UnknownType {
            what: "order command",
            value,
        }),
    }
}

#[cfg(test)]
mod tests {
    use crate::wire::command::encode;
    use crate::wire::command::{OrderCommand, decode};
    use crate::wire::{Asset, OrderId, Side, UserId};

    #[test]
    fn roundtrip_place() {
        let cmd = OrderCommand::Place {
            user_id: UserId(12),
            side: Side::Buy,
            price: 12,
            market: false,
            quantity: 123,
        };

        assert_eq!(decode(&encode(&cmd)), Ok(cmd))
    }

    #[test]
    fn roundtrip_cancel() {
        let cmd = OrderCommand::Cancel {
            user_id: UserId(12),
            id: OrderId(42),
        };

        assert_eq!(decode(&encode(&cmd)), Ok(cmd))
    }

    #[test]
    fn roundtrip_deposit() {
        let cmd = OrderCommand::Deposit {
            user_id: UserId(1),
            asset: Asset::Quote,
            quantity: 10_000,
        };

        assert_eq!(decode(&encode(&cmd)), Ok(cmd))
    }

    #[test]
    fn encode_to_bytes() {
        let cmd = OrderCommand::Place {
            user_id: UserId(7),
            side: Side::Buy,
            price: 100,
            market: false,
            quantity: 5,
        };
        let expected: [u8; 27] = [
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x07, 0x01, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x64, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x05,
        ];
        assert_eq!(encode(&cmd), expected)
    }
}

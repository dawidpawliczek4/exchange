pub mod command;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct OrderId(pub i64);

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct UserId(pub i64);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Side { Buy, Sell }
impl Side {
    pub fn to_wire(self) -> u8 {
        match self {
            Side::Sell => 0,
            Side::Buy => 1,
        }
    }

    pub fn from_wire(b: u8) -> Side {
        if b == 0 { Side::Sell } else { Side::Buy }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Asset { Quote, Base }
impl Asset {
    pub fn to_wire(self) -> u8 {
        match self {
            Asset::Quote => 0,
            Asset::Base => 1,
        }
    }

    pub fn from_wire(b: u8) -> Asset {
        if b == 0 { Asset::Quote } else { Asset::Base }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Order {
    pub id: OrderId,
    pub user_id: UserId,
    pub side: Side,
    pub price: i64,
    pub market: bool,
    pub quantity: i64,
}

impl Order {
    pub fn reduce(&mut self, by: i64) {
        self.quantity -= by;
    }
}
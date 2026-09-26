use crate::wire::{OrderId, Side, UserId};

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

#[cfg(test)]
mod tests {
    use crate::domain::order::Order;
    use crate::wire::{OrderId, Side, UserId};

    #[test]
    fn copy() {
        let mut original = Order {
            id: OrderId(1),
            user_id: UserId(1),
            side: Side::Buy,
            price: 0,
            market: false,
            quantity: 5,
        };

        let copy = &mut original;
        copy.reduce(2);
        assert_eq!(copy.quantity, 3);

        assert_eq!(original.quantity, 3);
    }
}

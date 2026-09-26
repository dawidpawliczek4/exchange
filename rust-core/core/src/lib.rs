pub mod decode_first_place;
pub mod wire;

fn limit_cost(price: i64, quantity: i64) -> Option<i64> {
    price.checked_mul(quantity)
}

#[cfg(test)]
mod tests {
    use crate::limit_cost;

    #[test]
    fn multiplies_a_number() {
        assert_eq!(limit_cost(2, 5), Some(10));
    }

    #[test]
    fn overflows_max_max() {
        assert_eq!(limit_cost(i64::MAX, i64::MAX), None)
    }

    #[test]
    fn overflows_minus_max() {
        assert_eq!(limit_cost(i64::MIN, -1), None)
    }

}
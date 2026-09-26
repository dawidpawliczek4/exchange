pub mod cursor;
pub mod decode_first_place;
pub mod domain;
mod wal;
pub mod wire;

#[derive(Debug, Clone, Copy)]
struct Order { id: i64, quantity: i64 }

// 1
fn a() {
    let orders = vec![Order { id: 1, quantity: 5 }];
    let first = &orders[0];
    println!("{}", first.id);
    // konczy sie tutaj borrow i wtedy dopiero mozemy spowrotem uzyc orders
    drop(orders);
}
// 2
fn b() {
    let mut orders = vec![Order { id: 1, quantity: 5 }];
    for o in orders.clone() {
        if o.quantity > 3 { orders.push(Order { id: 2, quantity: 1 }); } // chcemy zmodyfikowac vector ktorego uzywamy do iteracji - tutaj no trzeba skopiowac, potrzebujemy jednego snapshota dla iteracji
    }
}
// 3
fn c() -> &'static [u8] {
    let v = vec![1u8, 2, 3];
    &v[..] // klasyczek, po zakonczeniu funkcji v znika bo bylo na stosie. znaczy tutaj mamy akurat vec'a na heapie wiec inny przypadek - wykonuje sie drop .
}

fn c_naprawione() -> &'static [u8] {
    static V: [u8; 3] = [1u8, 2, 3];
    &V[..] // robimy poprostu V statyczna, ale to wydaje sie troche useelessss
}

// 4
fn d() {
    let mut o = Order { id: 1, quantity: 5 };
    let a = &mut o; // nie mozemy pozyczyc dwa razy mutowalnie
    a.quantity -= 2;
}

// 5
fn e() {
    let payload = vec![0u8; 27];
    let owned: Vec<u8> = payload;
    println!("{}", owned.len()); // triv
}

// 6
fn f(orders: &mut Vec<Order>) -> Option<&mut Order> { // zwracamy mutowalny order, wiec albo roibmy veca mutorwalnego albo wgl wywalamy mutowalnosc
    orders.iter_mut().find(|o| o.id == 1)
}
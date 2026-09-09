use std::{env, fs};
use std::fs::File;
use std::io::BufReader;
use std::path::Path;
use std::process::exit;

// cancel  (tag 0, 33B): [1B tag][8B sourceOffset][8B timestamp][8B orderId][8B userId]
// place   (tag 1, 51B): [1B tag][8B sourceOffset][8B timestamp][8B id][8B userId][1B side][8B price][1B market][8B quantity]
// deposit (tag 2, 34B): [1B tag][8B sourceOffset][8B timestamp][8B userId][1B asset][8B quantity]
struct WalCodec {
    
}


fn main() {
    let args: Vec<String> = env::args().collect();

    if args.len() != 2 {
        eprintln!("usage: journal-tool <path/to/journal.bin>");
        exit(1);
    }

    let path = Path::new(&args[1]);

    let data: Vec<u8> = fs::read(path).unwrap();



    for byte in data {

    }

}

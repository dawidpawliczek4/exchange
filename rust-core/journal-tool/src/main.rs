use exchange_core::decode_first_place::decode_first_place;
use std::process::exit;
use std::{env, fs};

// cancel  (tag 0, 33B): [1B tag][8B sourceOffset][8B timestamp][8B orderId][8B userId]
// place   (tag 1, 51B): [1B tag][8B sourceOffset][8B timestamp][8B id][8B userId][1B side][8B price][1B market][8B quantity]
// deposit (tag 2, 34B): [1B tag][8B sourceOffset][8B timestamp][8B userId][1B asset][8B quantity]

fn main() {
    let args: Vec<String> = env::args().collect();

    if args.len() != 2 {
        eprintln!("usage: journal-tool <path/to/journal.bin>");
        exit(2);
    }

    let data: Vec<u8> = match fs::read(&args[1]) {
        Ok(b) => b,
        Err(e) => {
            eprintln!("journal-tool: {}: {e}", args[1]);
            exit(1);
        }
    };

    match decode_first_place(&data) {
        Ok(s) => println!("{s}"),
        Err(e) => println!("Error: {e}"),
    }

    if data.len() < 9 {
        eprintln!("file shorter than one frame header");
        exit(1);
    };

    let len = u32::from_be_bytes([data[0], data[1], data[2], data[3]]);
    let crc = u32::from_be_bytes([data[4], data[5], data[6], data[7]]);
    let tag = data[8];
    let kind = match tag {
        0 => "cancel",
        1 => "place",
        2 => "deposit",
        _ => "unknown",
    };

    println!("frame: len={len} crc=0x{crc:08x} tag={tag} ({kind})");
    let s: String = data.iter().map(|b| format!("{b:02x}")).collect();
    println!("data: {s}");
}

fn hexdump(path: &str) {
    let data = fs::read(path);

    let data = match data {
        Ok(b) => b,
        Err(e) => {
            eprintln!("hexdump: {}: {e}", path);
            exit(1);
        }
    };

    if data.len() < 64 {
        eprintln!("hexdump: file is < 64 bytes!");
        exit(1);
    }

    let iter = data.as_chunks::<16>();
    let rest = iter.1;
    for (i, chunk) in iter.0.iter().enumerate() {
        let offset = i * 16;
        print!("{:08x}: ", offset);

        for chunk in chunk.chunks(2) {
            print!("{:02x}{:02x} ", chunk[0], chunk[1]);
        }

        for b in chunk {
            if b.is_ascii_graphic() {
                print!("{}", *b as char);
            } else {
                print!(".");
            }
        }

        println!();
    }

    if !rest.is_empty() {
        let offset = data.len() - rest.len();
        print!("{:08x}: ", offset);

        let mut how_many = 0;

        for chunk in rest.as_chunks::<2>().0 {
            print!("{:02x}{:02x} ", chunk[0], chunk[1]);
            how_many += 1;
        }

        if rest.len() % 2 != 0 {
            let last = rest.iter().last().unwrap();
            print!("{:02x}   ", last);
            how_many += 1;
        }

        for _ in how_many..8 {
            print!("     ");
        }

        for b in rest {
            if b.is_ascii_graphic() {
                print!("{}", *b as char);
            } else {
                print!(".");
            }
        }

        println!();
    }
}

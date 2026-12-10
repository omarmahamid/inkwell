use std::fs::{File, OpenOptions};
use std::io::{self, BufWriter, Write};
use std::sync::Mutex;
use tracing::info;

type Output = Box<dyn Write + Send>;

struct Locked(&'static Mutex<BufWriter<Output>>);

impl Write for Locked {
    fn write(&mut self, buf: &[u8]) -> io::Result<usize> {
        self.0.lock().unwrap().write(buf)
    }

    fn flush(&mut self) -> io::Result<()> {
        self.0.lock().unwrap().flush()
    }
}

fn open(target: &str) -> Output {
    if target == "-" {
        Box::new(io::stdout())
    } else {
        File::create(target).expect("create the log file");
        Box::new(OpenOptions::new().append(true).open(target).expect("open the log file"))
    }
}

fn log_in_threads(threads: u64, lines_per_thread: u64) {
    let workers: Vec<_> = (0..threads)
        .map(|_| {
            std::thread::spawn(move || {
                for order in 0..lines_per_thread {
                    info!(order, user = "alice", "order placed");
                }
            })
        })
        .collect();
    for worker in workers {
        worker.join().unwrap();
    }
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let threads: u64 = args[1].parse().unwrap();
    let lines_per_thread = args[2].parse::<u64>().unwrap() / threads;
    let target = args[3].as_str();
    let mode = args.get(4).map(String::as_str).unwrap_or("non-blocking");

    match mode {
        "default" => {
            let builder = tracing_subscriber::fmt().with_ansi(false);
            if target == "-" {
                tracing::subscriber::set_global_default(builder.finish()).unwrap();
            } else {
                File::create(target).expect("create the log file");
                let file = OpenOptions::new().append(true).open(target).expect("open the log file");
                tracing::subscriber::set_global_default(builder.with_writer(file).finish()).unwrap();
            }
            log_in_threads(threads, lines_per_thread);
        }
        "buffered" => {
            let shared: &'static Mutex<BufWriter<Output>> =
                Box::leak(Box::new(Mutex::new(BufWriter::with_capacity(64 << 10, open(target)))));
            let subscriber = tracing_subscriber::fmt().with_ansi(false).with_writer(move || Locked(shared)).finish();
            tracing::subscriber::set_global_default(subscriber).unwrap();
            log_in_threads(threads, lines_per_thread);
            shared.lock().unwrap().flush().unwrap();
        }
        "non-blocking" => {
            let (writer, guard) = tracing_appender::non_blocking::NonBlockingBuilder::default()
                .lossy(false)
                .finish(BufWriter::with_capacity(64 << 10, open(target)));
            let subscriber = tracing_subscriber::fmt().with_ansi(false).with_writer(writer).finish();
            tracing::subscriber::set_global_default(subscriber).unwrap();
            log_in_threads(threads, lines_per_thread);
            drop(guard);
        }
        other => panic!("unknown mode {other}"),
    }
}

# ADR-0016: A checkpoint is a snapshot the writer takes at a batch boundary, kept as one checksummed file

Status: proposed · Date: 2026-11-30

The snapshot codec, the writer's checkpoint step, the snapshot store and recovery from a
snapshot, feed sequence numbers included, exist. So do journal segments named by position.
The second thread, the two generations and segment deletion do not. What is still
undecided is listed as open at the end.

## Context

Recovery replays the whole journal ([ADR-0002](0002-single-writer-wal-before-match.md)),
so its time grows with the journal and the journal grows without bound. A checkpoint
bounds both: recovery loads a snapshot of the engine state and replays only the journal
written after it.

The state to capture is spread over two modules. The engine holds the book, the ledger
and the order-id counter ([ADR-0013](0013-engine-core-is-a-pure-function-of-wal-records.md)).
The shell holds the source-offset watermark. The matching service holds the two feed
sequence numbers ([ADR-0009](0009-engine-emits-facts-wire-is-a-projection.md)).

The feed producer sends asynchronously. Facts the engine has already emitted can still be
in the producer's buffer, and a crash loses them. Today recovery replays the journal from
its start and republishes them
([ADR-0006](0006-recovery-republishes-unpublished-events.md)). A snapshot that replaces
journal history removes that source.

## Decision

### Who takes the snapshot, and when

The writer thread takes it, between two batches. No other thread reads engine state, so
the single-writer rule holds and the hot path gains no lock.

A checkpoint is requested through the shell, which holds at most one pending request. The
writer checks for it on every turn of its loop and waits for commands with a timeout, so an
idle writer still sees it. Requests are not queued: a request made while another is pending
is refused with an error.

The caller gets a future. It completes when the snapshot is stored. It fails when the
checkpoint fails or the engine stops first. A failed checkpoint is logged and the writer
keeps matching, because the journal still holds everything.

The writer encodes the live structures straight into one byte array. That array is the
copy handed on, and no object graph is duplicated. Writing the file belongs to a second
thread, with one write in flight at a time, so the writer returns to matching after the
encode.

### What makes a snapshot safe to recover from

A snapshot may replace journal history only if every event produced before it is in
Kafka. The output port therefore has a checkpoint operation. The writer calls it first,
and the Kafka adapter flushes the producer before it returns.

The same call returns the output's own state as opaque bytes, and the snapshot stores them
unread. In the matching service they are the two feed sequence numbers. The engine keeps
knowing no wire concept, as ADR-0009 requires.

Recovery hands the bytes back before it replays the journal tail. The translator numbers
the tail from them and drops events the topics already hold, as ADR-0006 describes. A
snapshot whose sequence numbers are ahead of a topic stops startup: the topic lost events
the snapshot counts as published, and the journal that could rebuild them may be gone.

### What the snapshot holds

| Part             | Content                                                                 |
|------------------|-------------------------------------------------------------------------|
| version          | one byte; an unknown value fails loud                                   |
| output state     | length-prefixed opaque bytes from the output port                       |
| order-id counter | the id the next accepted order gets                                     |
| source watermark | the offset of the last command made durable                             |
| wallets          | every user's four amounts, ascending by user id                         |
| open orders      | bids from the best price, then asks from the best price, in queue order |
| journal position | the number of journal records the snapshot covers                       |
| checksum         | CRC32 over everything before it                                         |

The format is hand-written and fixed-width, like the journal and the wire. Equal states
give equal bytes, so a test can pin them. Orders are stored in priority order, and loading
appends each to its level, which restores time priority. The byte layout goes to
`architecture.md` when recovery reads it.

### How the file is kept

The engine hands the encoded snapshot to a snapshot store, a port like the command log. The
engine therefore does no file I/O, and a simulation can replace the store and inject its
faults. The file adapter lives in the matching service.

A snapshot is one immutable file. It is written under a temporary name and synced, then
renamed to its final name, and the directory is synced. The rename is atomic, so a crash
leaves either the whole snapshot or none. The final name contains the journal position.

Two generations stay on disk, and the journal is kept from the older one. Recovery takes
the newest snapshot whose checksum holds, then the older one. With no snapshot file at all
it replays the journal from its start. With a snapshot present and none readable, startup
stops: once segments are deleted, the journal before the snapshot is gone and a replay from
the start would rebuild a wrong state without an error. A snapshot that covers more records
than the journal holds stops startup for the same reason. Temporary files are ignored.

### The journal position is the engine's own count

The snapshot records how many journal records it covers. The shell counts them and passes
the position with every append. The journal names each segment after the position of its
first record, so recovery asks for a replay from the snapshot's position and the journal
finds the segment by name. Replay returns the position past the last record, and the
shell continues the count from there.

The source offset could serve instead, since every journal record carries one. Today the
two numbers coincide: the commands topic has one partition, every command gives exactly
one record, and no producer writes transactionally. Nothing relies on that. The engine
asks one thing of a source offset, that it increases, and uses it only to drop a
redelivered command. Finding the journal tail by offset would also require one record per
offset, which is an assumption about Kafka and about producer configuration. A producer
that turns on transactions would break it without touching the engine.

### Why not the others

- A separate snapshot thread reading state under a lock: the lock sits on the hot path,
  and its cost is how long the snapshot holds it.
- A checkpoint as a message in the command queue: the queue's element type and batch
  processing would change for something that is not a command, and a flag already says
  "at the next batch boundary".
- Waking the writer with a thread interrupt: an interrupt during a journal write closes
  the file channel.
- A blocking wait for commands: an idle writer would never see the flag.
- Java serialization: its bytes are not canonical, and they are tied to the shape of the
  classes.
- Named sequence fields in the snapshot: the engine module would know the feeds exist.
- The snapshot as an append-only log: a snapshot is valid only whole, and one file with
  one checksum behind a rename already gives that.
- One generation: a snapshot that turns out unreadable leaves nothing, because the journal
  before it is gone.
- Three generations: a third copy on the same disk guards against almost nothing the
  second does not.

## Consequences

- Recovery time is bounded by the checkpoint interval and no longer by the age of the
  system.
- A checkpoint pauses matching for the producer flush and the encode. The size of that
  pause is not yet measured.
- An idle writer wakes on every timeout. It is parked in between and burns no CPU.
- The output port gains an operation. Its default returns no state, so in-memory outputs
  in tests and benchmarks are unchanged.
- A change to the engine's state is now also a snapshot format change. The version byte
  makes an old snapshot fail loud, and the fallback is the journal.
- Feed topics still grow without bound. Retention on the commands and account topics is
  configuration. The market topic also needs a book snapshot for late subscribers, which
  is out of scope.

## Open

- The rule for deleting segments and old snapshots.
- What makes the request: an operator, a record count, or both.

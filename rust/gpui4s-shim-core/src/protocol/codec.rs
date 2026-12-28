use super::PROTOCOL_VERSION;
use super::command::Command;
use super::error::ProtocolError;
use super::event::Event;
use super::reader::{Reader, Result};
use super::writer::Writer;

/// The first 4 bytes of a batch of commands: `G4SC`.
pub(super) const COMMAND_MAGIC: u32 = u32::from_le_bytes(*b"G4SC");
/// The first 4 bytes of a batch of events: `G4SE`.
pub(super) const EVENT_MAGIC: u32 = u32::from_le_bytes(*b"G4SE");

/// The fewest bytes that a message can have: the operation code and the length of the payload.
const MIN_MESSAGE_SIZE: usize = 6;

/// The result of a decoder.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Batch<A> {
    /// The messages that the decoder knows, in the order of the batch.
    pub messages: Vec<A>,
    /// The operation codes of the messages that the decoder does not know, in the order of the
    /// batch.
    pub skipped: Vec<u16>,
}

/// Reads a batch of commands from Scala.
pub fn decode_commands(bytes: &[u8]) -> std::result::Result<Batch<Command>, ProtocolError> {
    decode(bytes, COMMAND_MAGIC, Command::read)
}

/// Makes a batch of events for Scala.
pub fn encode_events(events: &[Event]) -> Vec<u8> {
    encode(EVENT_MAGIC, events, Event::write)
}

pub(super) fn encode<A>(magic: u32, messages: &[A], write: fn(&A, &mut Writer)) -> Vec<u8> {
    let mut writer = Writer::default();
    writer.u32(magic);
    writer.u32(PROTOCOL_VERSION);
    writer.length(messages.len());
    for message in messages {
        write(message, &mut writer);
    }
    writer.into_bytes()
}

/// `read` gives `None` for an operation code that it does not know. The decoder then skips the
/// payload.
pub(super) fn decode<A>(
    bytes: &[u8],
    magic: u32,
    read: fn(u16, &mut Reader<'_>) -> Result<Option<A>>,
) -> Result<Batch<A>> {
    let mut reader = Reader::new(bytes);
    let found = reader.u32()?;
    if found != magic {
        return Err(ProtocolError::WrongMagic { found });
    }
    let found = reader.u32()?;
    if found != PROTOCOL_VERSION {
        return Err(ProtocolError::WrongVersion { found });
    }

    let count = reader.length(MIN_MESSAGE_SIZE)?;
    let mut batch = Batch {
        messages: Vec::new(),
        skipped: Vec::new(),
    };
    for _ in 0..count {
        let code = reader.u16()?;
        let mut payload = reader.section()?;
        match read(code, &mut payload)? {
            Some(message) => {
                payload.end()?;
                batch.messages.push(message);
            }
            None => batch.skipped.push(code),
        }
    }
    reader.end()?;
    Ok(batch)
}

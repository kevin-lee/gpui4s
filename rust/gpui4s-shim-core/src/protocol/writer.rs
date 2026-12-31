#[cfg(any(test, feature = "test-support"))]
use super::reader::presence;

/// A type that an encoder can write.
pub(super) trait Write {
    fn write(&self, writer: &mut Writer);
}

#[cfg(any(test, feature = "test-support"))]
impl<A: Write> Write for Option<A> {
    fn write(&self, writer: &mut Writer) {
        match self {
            None => writer.u8(presence::NONE),
            Some(value) => {
                writer.u8(presence::SOME);
                value.write(writer);
            }
        }
    }
}

impl Write for String {
    fn write(&self, writer: &mut Writer) {
        writer.string(self);
    }
}

/// Collects the bytes of a batch.
#[derive(Default)]
pub(super) struct Writer {
    bytes: Vec<u8>,
}

impl Writer {
    pub fn into_bytes(self) -> Vec<u8> {
        self.bytes
    }

    pub fn u8(&mut self, value: u8) {
        self.bytes.push(value);
    }

    pub fn u16(&mut self, value: u16) {
        self.bytes.extend_from_slice(&value.to_le_bytes());
    }

    pub fn u32(&mut self, value: u32) {
        self.bytes.extend_from_slice(&value.to_le_bytes());
    }

    #[cfg(any(test, feature = "test-support"))]
    pub fn i32(&mut self, value: i32) {
        self.bytes.extend_from_slice(&value.to_le_bytes());
    }

    pub fn u64(&mut self, value: u64) {
        self.bytes.extend_from_slice(&value.to_le_bytes());
    }

    pub fn f32(&mut self, value: f32) {
        self.bytes.extend_from_slice(&value.to_le_bytes());
    }

    /// Writes a length or a count. A batch never comes near 4 GB, because Scala keeps it in one
    /// array, which has at most `i32::MAX` bytes.
    pub fn length(&mut self, length: usize) {
        self.u32(length as u32);
    }

    pub fn section(&mut self, bytes: &[u8]) {
        self.length(bytes.len());
        self.bytes.extend_from_slice(bytes);
    }

    pub fn string(&mut self, value: &str) {
        self.section(value.as_bytes());
    }

    pub fn list<A: Write>(&mut self, items: &[A]) {
        self.length(items.len());
        for item in items {
            item.write(self);
        }
    }

    /// Writes the operation code, the length of the payload, and the payload.
    pub fn message(&mut self, code: u16, write_payload: impl FnOnce(&mut Writer)) {
        let mut payload = Writer::default();
        write_payload(&mut payload);
        self.u16(code);
        self.length(payload.bytes.len());
        self.bytes.extend_from_slice(&payload.bytes);
    }
}

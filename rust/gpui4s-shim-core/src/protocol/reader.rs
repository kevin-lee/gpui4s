use super::error::{CodeKind, NumberKind, ProtocolError};

pub(super) type Result<A> = std::result::Result<A, ProtocolError>;

/// A type that a decoder can read.
pub(super) trait Read: Sized {
    fn read(reader: &mut Reader<'_>) -> Result<Self>;
}

impl Read for String {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        reader.string()
    }
}

/// The first byte of a value that can be missing.
pub(super) mod presence {
    pub const NONE: u8 = 0;
    pub const SOME: u8 = 1;
}

impl<A: Read> Read for Option<A> {
    fn read(reader: &mut Reader<'_>) -> Result<Self> {
        let position = reader.position();
        match reader.u8()? {
            presence::NONE => Ok(None),
            presence::SOME => A::read(reader).map(Some),
            code => Err(ProtocolError::UnknownCode {
                kind: CodeKind::Presence,
                code: u32::from(code),
                position,
            }),
        }
    }
}

/// Reads values from `bytes[position..limit]`. It checks each length before it uses it, so it
/// never panics, and a wrong length never allocates memory.
pub(super) struct Reader<'a> {
    bytes: &'a [u8],
    position: usize,
    limit: usize,
}

impl<'a> Reader<'a> {
    pub fn new(bytes: &'a [u8]) -> Self {
        Self {
            bytes,
            position: 0,
            limit: bytes.len(),
        }
    }

    pub fn position(&self) -> usize {
        self.position
    }

    pub fn remaining(&self) -> usize {
        self.limit - self.position
    }

    pub fn out_of_range(kind: NumberKind, position: usize) -> ProtocolError {
        ProtocolError::NumberOutOfRange { kind, position }
    }

    fn array<const N: usize>(&mut self) -> Result<[u8; N]> {
        let cut_off = ProtocolError::CutOff {
            needed: N,
            remaining: self.remaining(),
            position: self.position,
        };
        let value = self.bytes[self.position..self.limit]
            .first_chunk::<N>()
            .copied()
            .ok_or(cut_off)?;
        self.position += N;
        Ok(value)
    }

    pub fn u8(&mut self) -> Result<u8> {
        self.array().map(u8::from_le_bytes)
    }

    pub fn u16(&mut self) -> Result<u16> {
        self.array().map(u16::from_le_bytes)
    }

    pub fn u32(&mut self) -> Result<u32> {
        self.array().map(u32::from_le_bytes)
    }

    pub fn i32(&mut self) -> Result<i32> {
        self.array().map(i32::from_le_bytes)
    }

    pub fn u64(&mut self) -> Result<u64> {
        self.array().map(u64::from_le_bytes)
    }

    pub fn f32(&mut self) -> Result<f32> {
        self.array().map(f32::from_le_bytes)
    }

    /// Reads a length or a count of items that have at least `min_size` bytes each.
    pub fn length(&mut self, min_size: usize) -> Result<usize> {
        let position = self.position;
        let length = self.u32()?;
        let remaining = self.remaining();
        match usize::try_from(length) {
            Ok(count) if count <= remaining / min_size => Ok(count),
            _ => Err(ProtocolError::LengthTooLarge {
                length,
                remaining,
                position,
            }),
        }
    }

    /// Reads a length, and gives a reader for that many bytes. This reader continues after them.
    pub fn section(&mut self) -> Result<Reader<'a>> {
        let length = self.length(1)?;
        let start = self.position;
        self.position += length;
        Ok(Reader {
            bytes: self.bytes,
            position: start,
            limit: self.position,
        })
    }

    /// Reads a length, and gives that many bytes.
    pub fn bytes(&mut self) -> Result<&'a [u8]> {
        let section = self.section()?;
        Ok(&section.bytes[section.position..section.limit])
    }

    pub fn string(&mut self) -> Result<String> {
        let section = self.section()?;
        std::str::from_utf8(&section.bytes[section.position..section.limit])
            .map(str::to_owned)
            .map_err(|_| ProtocolError::InvalidUtf8 {
                position: section.position,
            })
    }

    pub fn list<A: Read>(&mut self, min_size: usize) -> Result<Vec<A>> {
        let count = self.length(min_size)?;
        (0..count).map(|_| A::read(self)).collect()
    }

    /// Reads a code of 1 byte.
    pub fn code<A>(&mut self, kind: CodeKind, from_code: fn(u8) -> Option<A>) -> Result<A> {
        let position = self.position;
        let code = self.u8()?;
        from_code(code).ok_or(ProtocolError::UnknownCode {
            kind,
            code: u32::from(code),
            position,
        })
    }

    /// Fails when bytes remain.
    pub fn end(&self) -> Result<()> {
        match self.remaining() {
            0 => Ok(()),
            count => Err(ProtocolError::TrailingBytes {
                count,
                position: self.position,
            }),
        }
    }
}

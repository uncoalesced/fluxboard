// Engineered by uncoalesced

//! Zero-copy reader for FluxBoard's `"FLB2"` bigram language model.
//!
//! Layout (little-endian):
//! - `[4] "FLB2"`
//! - `[4] record_count: u32`
//! - `[record_count * 4] sorted u32 record_offsets` (by `prev_word` UTF-8 ascending)
//! - Record:
//!   - `[1] prev_len | [prev_len] prev_utf8 | [1] follower_count`
//!   - `follower_count * ([1] next_len | [next_len] next_utf8 | [1] weight)`

pub const FLB2_MAGIC: &[u8; 4] = b"FLB2";
pub const FLB2_HEADER_SIZE: usize = 8;

/// Zero-copy view over an `"FLB2"` bigram table byte slice.
#[derive(Debug, Clone, Copy)]
pub struct Flb2Table<'a> {
    data: &'a [u8],
    record_count: u32,
    table_end: usize,
}

impl<'a> Flb2Table<'a> {
    /// Validates `"FLB2"` header and offset table bounds without allocating.
    pub fn parse(data: &'a [u8]) -> Result<Self, &'static str> {
        if data.len() < FLB2_HEADER_SIZE {
            return Err("FLB2 buffer shorter than 8-byte header");
        }
        if &data[0..4] != FLB2_MAGIC {
            return Err("FLB2 magic mismatch");
        }
        let record_count = u32::from_le_bytes([data[4], data[5], data[6], data[7]]);
        let offsets_bytes = (record_count as usize)
            .checked_mul(4)
            .ok_or("FLB2 offset table size overflow")?;
        let table_end = FLB2_HEADER_SIZE
            .checked_add(offsets_bytes)
            .ok_or("FLB2 table end overflow")?;
        if table_end > data.len() {
            return Err("FLB2 offset table exceeds buffer bounds");
        }
        Ok(Self {
            data,
            record_count,
            table_end,
        })
    }

    #[inline]
    pub fn record_count(&self) -> u32 {
        self.record_count
    }

    #[inline]
    fn read_key_and_followers_offset(&self, idx: u32) -> Option<(&'a [u8], usize)> {
        if idx >= self.record_count {
            return None;
        }
        let entry_pos = FLB2_HEADER_SIZE + (idx as usize) * 4;
        let rec_off = u32::from_le_bytes([
            self.data[entry_pos],
            self.data[entry_pos + 1],
            self.data[entry_pos + 2],
            self.data[entry_pos + 3],
        ]) as usize;
        if rec_off < self.table_end || rec_off >= self.data.len() {
            return None;
        }
        let key_len = self.data[rec_off] as usize;
        let key_start = rec_off.checked_add(1)?;
        let key_end = key_start.checked_add(key_len)?;
        if key_end >= self.data.len() {
            return None;
        }
        Some((&self.data[key_start..key_end], key_end))
    }

    /// Binary-searches `prev_word` directly inside the mapped bytes (zero heap allocation).
    pub fn followers(&self, prev_word: &str) -> Option<Flb2FollowerIter<'a>> {
        if prev_word.is_empty() || self.record_count == 0 {
            return None;
        }
        let target = prev_word.as_bytes();
        let mut lo: u32 = 0;
        let mut hi: u32 = self.record_count;
        while lo < hi {
            let mid = lo + (hi - lo) / 2;
            let (key, count_pos) = self.read_key_and_followers_offset(mid)?;
            match key.cmp(target) {
                std::cmp::Ordering::Equal => {
                    let count = self.data[count_pos];
                    return Some(Flb2FollowerIter {
                        data: self.data,
                        pos: count_pos + 1,
                        remaining: count,
                    });
                }
                std::cmp::Ordering::Less => lo = mid + 1,
                std::cmp::Ordering::Greater => hi = mid,
            }
        }
        None
    }

    /// Returns follower weight (`1..=255`) for `(prev_word, next_word)`, or `0` if absent.
    #[inline]
    pub fn follower_weight(&self, prev_word: &str, next_word: &str) -> u8 {
        let Some(iter) = self.followers(prev_word) else {
            return 0;
        };
        let target = next_word.as_bytes();
        for (word, wt) in iter {
            if word.as_bytes() == target {
                return wt;
            }
        }
        0
    }
}

/// Zero-allocation iterator over a record's `(next_word, weight)` followers.
pub struct Flb2FollowerIter<'a> {
    data: &'a [u8],
    pos: usize,
    remaining: u8,
}

impl<'a> Iterator for Flb2FollowerIter<'a> {
    type Item = (&'a str, u8);

    fn next(&mut self) -> Option<Self::Item> {
        while self.remaining > 0 {
            self.remaining -= 1;
            if self.pos >= self.data.len() {
                self.remaining = 0;
                return None;
            }
            let word_len = self.data[self.pos] as usize;
            let word_start = self.pos.checked_add(1)?;
            let word_end = word_start.checked_add(word_len)?;
            let weight_pos = word_end;
            let next_pos = weight_pos.checked_add(1)?;
            if next_pos > self.data.len() {
                self.remaining = 0;
                return None;
            }
            let weight = self.data[weight_pos];
            self.pos = next_pos;
            if let Ok(word) = std::str::from_utf8(&self.data[word_start..word_end]) {
                return Some((word, weight));
            }
        }
        None
    }
}

// Engineered by uncoalesced

//! Zero-copy reader for FluxBoard's `"FLC2"` trie format (shared core + regional delta).
//!
//! Layout (all integers little-endian):
//! - Header (16 bytes): `[4] "FLC2" | [1] version=2 | [1] flags | [2] reserved=0 | [4] node_count | [4] root_offset (16)`
//! - Node: `[1] freq | [1] node_flags | [1] child_count | child_count * ([2] char_u16 + [3] child_offset_u24)`

pub const FLC2_MAGIC: &[u8; 4] = b"FLC2";
pub const FLC2_VERSION: u8 = 2;
pub const FLC2_HEADER_SIZE: usize = 16;
pub const FLC2_HDR_FLAG_DELTA: u8 = 0x01;

pub const FLAG_TERMINAL: u8 = 0x01;
pub const FLAG_TIER1: u8 = 0x02;
pub const FLAG_PROPER_NOUN: u8 = 0x04;
pub const FLAG_CONTRACTION: u8 = 0x08;
pub const FLAG_SUPPRESSED: u8 = 0x10;
pub const FLAG_VARIANT_PREFERRED: u8 = 0x20;

const NODE_HEADER_SIZE: usize = 3;
const CHILD_ENTRY_SIZE: usize = 5;

/// Parsed node header with pre-validated slice offset for its sorted child table.
#[derive(Debug, Clone, Copy)]
pub struct Flc2Node {
    pub freq: u8,
    pub flags: u8,
    pub child_count: u8,
    pub children_offset: usize,
}

/// Zero-copy view over an `"FLC2"` trie byte slice.
#[derive(Debug, Clone, Copy)]
pub struct Flc2Trie<'a> {
    data: &'a [u8],
    is_delta: bool,
    node_count: u32,
    root_offset: u32,
}

impl<'a> Flc2Trie<'a> {
    /// Validates header fields and root node bounds without heap allocation.
    pub fn parse(data: &'a [u8]) -> Result<Self, &'static str> {
        if data.len() < FLC2_HEADER_SIZE {
            return Err("FLC2 buffer shorter than 16-byte header");
        }
        if &data[0..4] != FLC2_MAGIC {
            return Err("FLC2 magic mismatch");
        }
        if data[4] != FLC2_VERSION {
            return Err("FLC2 unsupported version");
        }
        let header_flags = data[5];
        let reserved = u16::from_le_bytes([data[6], data[7]]);
        if reserved != 0 {
            return Err("FLC2 non-zero reserved header bytes");
        }
        let node_count = u32::from_le_bytes([data[8], data[9], data[10], data[11]]);
        let root_offset = u32::from_le_bytes([data[12], data[13], data[14], data[15]]);
        if root_offset as usize != FLC2_HEADER_SIZE {
            return Err("FLC2 root_offset must equal 16");
        }
        if node_count == 0 {
            return Err("FLC2 node_count must be positive");
        }
        let trie = Self {
            data,
            is_delta: (header_flags & FLC2_HDR_FLAG_DELTA) != 0,
            node_count,
            root_offset,
        };
        if trie.node_at(root_offset).is_none() {
            return Err("FLC2 root node exceeds buffer bounds");
        }
        Ok(trie)
    }

    #[inline]
    pub fn is_delta(&self) -> bool {
        self.is_delta
    }

    #[inline]
    pub fn node_count(&self) -> u32 {
        self.node_count
    }

    #[inline]
    pub fn root_offset(&self) -> u32 {
        self.root_offset
    }

    #[inline]
    pub fn node_at(&self, offset: u32) -> Option<Flc2Node> {
        let off = offset as usize;
        if off < FLC2_HEADER_SIZE {
            return None;
        }
        let hdr_end = off.checked_add(NODE_HEADER_SIZE)?;
        if hdr_end > self.data.len() {
            return None;
        }
        let freq = self.data[off];
        let flags = self.data[off + 1];
        let child_count = self.data[off + 2];
        let children_bytes = (child_count as usize).checked_mul(CHILD_ENTRY_SIZE)?;
        let node_end = hdr_end.checked_add(children_bytes)?;
        if node_end > self.data.len() {
            return None;
        }
        Some(Flc2Node {
            freq,
            flags,
            child_count,
            children_offset: hdr_end,
        })
    }

    #[inline]
    pub fn child_entry(&self, node: &Flc2Node, index: usize) -> Option<(u16, u32)> {
        if index >= node.child_count as usize {
            return None;
        }
        let pos = node.children_offset + index * CHILD_ENTRY_SIZE;
        let end = pos.checked_add(CHILD_ENTRY_SIZE)?;
        if end > self.data.len() {
            return None;
        }
        let ch = u16::from_le_bytes([self.data[pos], self.data[pos + 1]]);
        let child_off = u32::from_le_bytes([
            self.data[pos + 2],
            self.data[pos + 3],
            self.data[pos + 4],
            0,
        ]);
        if (child_off as usize) < FLC2_HEADER_SIZE
            || (child_off as usize).saturating_add(NODE_HEADER_SIZE) > self.data.len()
        {
            return None;
        }
        Some((ch, child_off))
    }

    /// Binary-searches sorted child entries for UTF-16 code unit `target`.
    #[inline]
    pub fn find_child(&self, node: &Flc2Node, target: u16) -> Option<u32> {
        let mut lo: usize = 0;
        let mut hi: usize = node.child_count as usize;
        while lo < hi {
            let mid = lo + (hi - lo) / 2;
            let pos = node.children_offset + mid * CHILD_ENTRY_SIZE;
            if pos + CHILD_ENTRY_SIZE > self.data.len() {
                return None;
            }
            let code = u16::from_le_bytes([self.data[pos], self.data[pos + 1]]);
            if code == target {
                let off = u32::from_le_bytes([
                    self.data[pos + 2],
                    self.data[pos + 3],
                    self.data[pos + 4],
                    0,
                ]);
                if (off as usize) < FLC2_HEADER_SIZE
                    || (off as usize).saturating_add(NODE_HEADER_SIZE) > self.data.len()
                {
                    return None;
                }
                return Some(off);
            }
            if code < target {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        None
    }

    /// Walks `word` by UTF-16 code units and returns the terminal node offset, if present.
    pub fn walk_offset(&self, word: &str) -> Option<u32> {
        let mut off = self.root_offset;
        for unit in word.encode_utf16() {
            let node = self.node_at(off)?;
            off = self.find_child(&node, unit)?;
        }
        Some(off)
    }

    /// Returns raw `(freq, flags)` at `word`'s node when either `TERMINAL` or `SUPPRESSED` is set.
    pub fn lookup_raw(&self, word: &str) -> Option<(u8, u8)> {
        if word.is_empty() {
            return None;
        }
        let off = self.walk_offset(word)?;
        let node = self.node_at(off)?;
        if (node.flags & (FLAG_TERMINAL | FLAG_SUPPRESSED)) != 0 {
            Some((node.freq, node.flags))
        } else {
            None
        }
    }

    /// Returns `(freq, flags)` for a non-suppressed terminal word.
    pub fn lookup(&self, word: &str) -> Option<(u8, u8)> {
        let (freq, flags) = self.lookup_raw(word)?;
        if (flags & FLAG_SUPPRESSED) != 0 || (flags & FLAG_TERMINAL) == 0 {
            None
        } else {
            Some((freq, flags))
        }
    }

    /// Collects terminal words matching `prefix`, ordered by descending frequency.
    pub fn collect_prefix(
        &self,
        prefix: &str,
        max_results: usize,
        tier1_only: bool,
        max_depth_extra: usize,
        out: &mut Vec<(String, u8, u8)>,
    ) {
        if max_results == 0 {
            return;
        }
        let Some(start_off) = self.walk_offset(prefix) else {
            return;
        };
        let mut buf: Vec<u16> = prefix.encode_utf16().collect();
        let mut collected: Vec<(String, u8, u8)> = Vec::new();
        let mut visited: usize = 0;
        let max_visited: usize = 4_096;

        fn dfs(
            trie: &Flc2Trie<'_>,
            off: u32,
            depth_extra: usize,
            max_depth_extra: usize,
            tier1_only: bool,
            buf: &mut Vec<u16>,
            out: &mut Vec<(String, u8, u8)>,
            visited: &mut usize,
            max_visited: usize,
        ) {
            if *visited >= max_visited {
                return;
            }
            *visited += 1;
            let Some(node) = trie.node_at(off) else {
                return;
            };
            if depth_extra > 0
                && (node.flags & FLAG_TERMINAL) != 0
                && (node.flags & FLAG_SUPPRESSED) == 0
                && (!tier1_only || (node.flags & FLAG_TIER1) != 0)
            {
                if let Ok(word) = String::from_utf16(buf) {
                    out.push((word, node.freq, node.flags));
                }
            }
            if depth_extra >= max_depth_extra {
                return;
            }
            for idx in 0..node.child_count as usize {
                let Some((ch, child_off)) = trie.child_entry(&node, idx) else {
                    continue;
                };
                buf.push(ch);
                dfs(
                    trie,
                    child_off,
                    depth_extra + 1,
                    max_depth_extra,
                    tier1_only,
                    buf,
                    out,
                    visited,
                    max_visited,
                );
                buf.pop();
            }
        }

        dfs(
            self,
            start_off,
            0,
            max_depth_extra,
            tier1_only,
            &mut buf,
            &mut collected,
            &mut visited,
            max_visited,
        );
        collected.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
        collected.truncate(max_results);
        out.extend(collected);
    }
}

/// Pairs the shared core `"FLC2"` trie with an optional regional delta trie.
/// Delta is always queried first; `FLAG_SUPPRESSED` in delta masks core entries.
#[derive(Debug, Clone, Copy)]
pub struct CombinedDict<'a> {
    pub core: Flc2Trie<'a>,
    pub delta: Option<Flc2Trie<'a>>,
}

impl<'a> CombinedDict<'a> {
    pub fn new(core: Flc2Trie<'a>, delta: Option<Flc2Trie<'a>>) -> Self {
        Self { core, delta }
    }

    /// Resolves `(freq, flags)` checking delta before core and honoring `FLAG_SUPPRESSED`.
    #[inline]
    pub fn lookup(&self, word: &str) -> Option<(u8, u8)> {
        if let Some(delta) = self.delta {
            if let Some((freq, flags)) = delta.lookup_raw(word) {
                if (flags & FLAG_SUPPRESSED) != 0 {
                    return None;
                }
                if (flags & FLAG_TERMINAL) != 0 {
                    return Some((freq, flags));
                }
            }
        }
        let (freq, flags) = self.core.lookup_raw(word)?;
        if (flags & FLAG_SUPPRESSED) != 0 || (flags & FLAG_TERMINAL) == 0 {
            None
        } else {
            Some((freq, flags))
        }
    }

    /// True if `word` exists in either Tier 1 or Tier 2 (and is not suppressed by delta).
    #[inline]
    pub fn has_word(&self, word: &str) -> bool {
        self.lookup(word).is_some()
    }

    /// True if `word` resolves to an effective Tier 1 entry after applying delta overrides.
    #[inline]
    pub fn is_tier1(&self, word: &str) -> bool {
        self.lookup(word)
            .is_some_and(|(_, flags)| (flags & FLAG_TIER1) != 0)
    }
}

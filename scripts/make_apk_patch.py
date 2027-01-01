#!/usr/bin/env python3
"""
Builds a compact, byte-exact binary delta patch (SFP1) from base.apk -> target.apk.
Uses zero external dependencies (Python standard library only).

Patch format (big-endian):
  - magic:           4 bytes  "SFP1"
  - baseVersionCode: int32
  - targetVersionCode: int32
  - baseSha256:      32 bytes
  - targetSha256:    32 bytes
  - targetSize:      int64
  - opCount:         int32
  - ops[opCount]:
      - 0x01 (COPY):         srcOffset:int64, length:int64
      - 0x02 (LITERAL_GZIP): compLen:int32, gzipBytes[compLen]

Because unchanged regions are copied verbatim by byte offset and changed regions are
emitted as gzip-compressed literals, the reconstructed APK is bit-for-bit identical to
target.apk — preserving zipalign padding, APK Signature Scheme v2/v3 blocks, and SHA-256.
"""
import argparse
import gzip
import hashlib
import os
import struct
import sys
import zipfile
from typing import Dict, List, Tuple

MAGIC = b"SFP1"
OP_COPY = 1
OP_LITERAL_GZIP = 2
CHUNK_SIZE = 16 * 1024  # 16 KB block matching inside changed entries


def sha256_file(path: str) -> bytes:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while True:
            buf = f.read(1024 * 1024)
            if not buf:
                break
            h.update(buf)
    return h.digest()


def read_local_payload_map(apk_path: str) -> Tuple[List[Tuple[int, int, str, int]], Dict[Tuple[int, int], int], Dict[str, Tuple[int, int, int]]]:
    """
    Returns:
      - entries: sorted list of (data_start, compress_size, filename, crc)
      - by_crc_size: {(crc, compress_size): data_start}
      - by_name: {filename: (data_start, compress_size, crc)}
    """
    entries: List[Tuple[int, int, str, int]] = []
    by_crc_size: Dict[Tuple[int, int], int] = {}
    by_name: Dict[str, Tuple[int, int, int]] = {}
    with zipfile.ZipFile(apk_path, "r") as zf, open(apk_path, "rb") as f:
        for info in zf.infolist():
            f.seek(info.header_offset)
            lh = f.read(30)
            if len(lh) < 30 or lh[:4] != b"PK\x03\x04":
                continue
            fname_len, extra_len = struct.unpack("<HH", lh[26:30])
            data_start = info.header_offset + 30 + fname_len + extra_len
            size = info.compress_size
            if size <= 0:
                continue
            entries.append((data_start, size, info.filename, info.CRC))
            by_crc_size.setdefault((info.CRC, size), data_start)
            by_name[info.filename] = (data_start, size, info.CRC)
    entries.sort(key=lambda t: t[0])
    return entries, by_crc_size, by_name


def append_copy(ops: List[Tuple[int, int, bytes]], src_offset: int, length: int) -> None:
    if length <= 0:
        return
    if ops and ops[-1][0] == OP_COPY:
        prev_off = ops[-1][1]
        prev_len = struct.unpack(">Q", ops[-1][2])[0]
        if prev_off + prev_len == src_offset:
            ops[-1] = (OP_COPY, prev_off, struct.pack(">Q", prev_len + length))
            return
    ops.append((OP_COPY, src_offset, struct.pack(">Q", length)))


def append_literal_with_chunk_match(
    ops: List[Tuple[int, int, bytes]],
    gap_bytes: bytes,
    chunk_index: Dict[bytes, int],
    base_data: bytes,
) -> None:
    if not gap_bytes:
        return
    if len(gap_bytes) < CHUNK_SIZE or not chunk_index:
        ops.append((OP_LITERAL_GZIP, 0, gzip.compress(gap_bytes, compresslevel=9)))
        return

    n = len(gap_bytes)
    pos = 0
    lit_buf = bytearray()

    while pos + CHUNK_SIZE <= n:
        digest = hashlib.blake2b(gap_bytes[pos : pos + CHUNK_SIZE], digest_size=16).digest()
        base_off = chunk_index.get(digest)
        if base_off is not None and base_data[base_off : base_off + CHUNK_SIZE] == gap_bytes[pos : pos + CHUNK_SIZE]:
            if lit_buf:
                ops.append((OP_LITERAL_GZIP, 0, gzip.compress(bytes(lit_buf), compresslevel=9)))
                lit_buf.clear()
            # Extend exact match greedily
            match_len = CHUNK_SIZE
            while (
                pos + match_len < n
                and base_off + match_len < len(base_data)
                and gap_bytes[pos + match_len] == base_data[base_off + match_len]
            ):
                # Extend in 4KB jumps when possible
                step = min(4096, n - (pos + match_len), len(base_data) - (base_off + match_len))
                if step > 1 and gap_bytes[pos + match_len : pos + match_len + step] == base_data[base_off + match_len : base_off + match_len + step]:
                    match_len += step
                else:
                    match_len += 1
            append_copy(ops, base_off, match_len)
            pos += match_len
        else:
            lit_buf.extend(gap_bytes[pos : pos + 1024] if pos + 1024 <= n else gap_bytes[pos:])
            pos += 1024 if pos + 1024 <= n else (n - pos)

    if pos < n:
        lit_buf.extend(gap_bytes[pos:])
    if lit_buf:
        ops.append((OP_LITERAL_GZIP, 0, gzip.compress(bytes(lit_buf), compresslevel=9)))


def build_patch(base_apk: str, base_code: int, target_apk: str, target_code: int, out_path: str) -> None:
    base_sha = sha256_file(base_apk)
    target_sha = sha256_file(target_apk)
    target_size = os.path.getsize(target_apk)

    with open(base_apk, "rb") as fb:
        base_data = fb.read()
    with open(target_apk, "rb") as ft:
        target_data = ft.read()

    base_entries, base_by_crc_size, base_by_name = read_local_payload_map(base_apk)
    target_entries, _, _ = read_local_payload_map(target_apk)

    # Build 16 KB chunk index over base entries whose name exists in target OR all small/changed entries
    # (Skip massive unchanged .so blobs to keep indexing instantaneous)
    matched_base_ranges = set()
    matched_target_spans: List[Tuple[int, int, int]] = []  # (target_start, length, base_start)

    for t_start, t_size, t_name, t_crc in target_entries:
        b_start = None
        same_name = base_by_name.get(t_name)
        if same_name is not None and same_name[1] == t_size and same_name[2] == t_crc:
            b_start = same_name[0]
        else:
            b_start = base_by_crc_size.get((t_crc, t_size))

        if b_start is not None and target_data[t_start : t_start + t_size] == base_data[b_start : b_start + t_size]:
            matched_target_spans.append((t_start, t_size, b_start))
            matched_base_ranges.add((b_start, t_size))

    # Build chunk hash index for unmatched base entries (like previous classes*.dex, resources.arsc)
    chunk_index: Dict[bytes, int] = {}
    for b_start, b_size, b_name, _ in base_entries:
        if (b_start, b_size) in matched_base_ranges:
            continue
        if b_size < CHUNK_SIZE:
            continue
        # Only index up to 64 MB of unmatched data to bound CI memory/time
        off = b_start
        end = b_start + b_size
        while off + CHUNK_SIZE <= end:
            digest = hashlib.blake2b(base_data[off : off + CHUNK_SIZE], digest_size=16).digest()
            chunk_index.setdefault(digest, off)
            off += CHUNK_SIZE
            if len(chunk_index) > 8192:
                break

    ops: List[Tuple[int, int, bytes]] = []
    cursor = 0
    matched_target_spans.sort(key=lambda t: t[0])

    for t_start, t_size, b_start in matched_target_spans:
        if t_start < cursor:
            continue
        if t_start > cursor:
            append_literal_with_chunk_match(ops, target_data[cursor:t_start], chunk_index, base_data)
        append_copy(ops, b_start, t_size)
        cursor = t_start + t_size

    if cursor < target_size:
        append_literal_with_chunk_match(ops, target_data[cursor:target_size], chunk_index, base_data)

    os.makedirs(os.path.dirname(os.path.abspath(out_path)), exist_ok=True)
    with open(out_path, "wb") as out:
        out.write(MAGIC)
        out.write(struct.pack(">ii", base_code, target_code))
        out.write(base_sha)
        out.write(target_sha)
        out.write(struct.pack(">Qi", target_size, len(ops)))
        for op_type, src_off, payload in ops:
            out.write(struct.pack(">B", op_type))
            if op_type == OP_COPY:
                out.write(struct.pack(">Q", src_off))
                out.write(payload)  # packed length int64
            else:
                out.write(struct.pack(">i", len(payload)))
                out.write(payload)

    patch_size = os.path.getsize(out_path)
    ratio = (patch_size / target_size * 100.0) if target_size else 100.0
    print(
        f"Built SFP1 patch: {out_path}\n"
        f"  base:   vCode={base_code} sha256={base_sha.hex()[:16]}...\n"
        f"  target: vCode={target_code} size={target_size / 1024 / 1024:.2f} MB sha256={target_sha.hex()[:16]}...\n"
        f"  patch:  {patch_size / 1024 / 1024:.2f} MB ({ratio:.1f}% of full APK), ops={len(ops)}"
    )


def main() -> None:
    parser = argparse.ArgumentParser(description="Build SFP1 binary delta patch between two APKs.")
    parser.add_argument("--base", required=True, help="Previous APK path")
    parser.add_argument("--base-code", required=True, type=int, help="Previous versionCode")
    parser.add_argument("--target", required=True, help="New APK path")
    parser.add_argument("--target-code", required=True, type=int, help="New versionCode")
    parser.add_argument("--out", required=True, help="Output .sfp patch path")
    args = parser.parse_args()
    build_patch(args.base, args.base_code, args.target, args.target_code, args.out)


if __name__ == "__main__":
    main()

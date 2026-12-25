#!/usr/bin/env python3
"""Normalize an apksig-signed APK by removing the verity padding pair.

Modern apksig always appends a "verity padding" ID-value pair
(0x42726577) to the APK Signing Block so the block size is a multiple of
4096 bytes. Some Android native verifiers (notably OEM builds) mishandle
that pair and then compute the v2/v3 content digest over the wrong byte
ranges, rejecting the APK with "SHA-256 digest of contents did not
verify" even though `apksigner verify` passes. Manually re-signed APKs
(from tools bundling older apksig without the padding pair) install fine.

Removing the padding pair does NOT invalidate the existing signatures:
the v2/v3 content digest is computed over [start, blockStart) +
[blockEnd, cdStart) + CD + EOCD-with-CD-offset:=blockStart. The padding
pair lives inside the block, so blockStart does not move, the EOCD used
for digesting is byte-identical, and the stored digests/signatures stay
valid. Only the real EOCD central-directory offset shifts.

The script prints forensic details (block pairs, pre-block zero run,
stored vs recomputed digests) and fails hard on any structural surprise.
"""

import hashlib
import os
import struct
import sys

VERITY_PADDING_BLOCK_ID = 0x42726577
STD_SHA256_ALGO = 0x0103
CHUNK = 1 << 20


def u32(buf, off):
    return struct.unpack_from("<I", buf, off)[0]


def u64(buf, off):
    return struct.unpack_from("<Q", buf, off)[0]


def rdlen(buf, off):
    """Read a u32-length-prefixed blob. Returns (blob, next_offset)."""
    n = u32(buf, off)
    start = off + 4
    return bytes(buf[start:start + n]), start + n


def digests_in_signed_data(signed_data):
    """signed_data -> sequence of (algoId, digest) from the digests list."""
    digests_blob, _ = rdlen(signed_data, 0)
    out = {}
    off = 0
    while off < len(digests_blob):
        entry, off = rdlen(digests_blob, off)
        algo = u32(entry, 0)
        digest, _ = rdlen(entry, 4)
        out[algo] = digest
    return out


def digests_in_scheme_block(block):
    """v2/v3 scheme block -> list of per-signer digest dicts."""
    signers_blob, _ = rdlen(block, 0)
    result = []
    off = 0
    while off < len(signers_blob):
        signer, off = rdlen(signers_blob, off)
        signed_data, _ = rdlen(signer, 0)
        result.append(digests_in_signed_data(signed_data))
    return result


def digest_segments(segments):
    """apksig chunked SHA-256: per-segment 1 MB chunks, each hashed as
    SHA256(0xa5 || u32le(len) || chunk); final digest over
    0x5a || u32le(chunk_count) || concatenated chunk digests."""
    chunk_hashes = []
    for sec in segments:
        for off in range(0, len(sec), CHUNK):
            chunk = sec[off:off + CHUNK]
            chunk_hashes.append(hashlib.sha256(
                b"\xa5" + struct.pack("<I", len(chunk)) + chunk).digest())
    return hashlib.sha256(
        b"\x5a" + struct.pack("<I", len(chunk_hashes)) + b"".join(chunk_hashes)
    ).digest()


def chunked_digest(data, block_start, block_end, cd_off, eocd_pos):
    """Spec content digest: segments are [before signing block],
    [between block end and CD], [CD], [EOCD with CD offset := block start]."""
    eocd_mod = bytearray(data[eocd_pos:])
    struct.pack_into("<I", eocd_mod, 16, block_start)
    return digest_segments([
        bytes(data[:block_start]),
        bytes(data[block_end:cd_off]),
        bytes(data[cd_off:eocd_pos]),
        bytes(eocd_mod),
    ])


def parse_attr_list(blob):
    out = []
    off = 0
    while off + 4 <= len(blob):
        entry, off = rdlen(blob, off)
        if len(entry) >= 4:
            out.append("{}={}B:{}".format(hex(u32(entry, 0)), len(entry) - 4, entry[4:12].hex()))
        else:
            out.append("bad{}B".format(len(entry)))
    return ",".join(out) or "none"


def count_lp_items(blob):
    n = 0
    off = 0
    while off < len(blob):
        _, off = rdlen(blob, off)
        n += 1
    return n


def digest_algos(dig_blob):
    algos = []
    off = 0
    while off < len(dig_blob):
        entry, off = rdlen(dig_blob, off)
        algos.append(hex(u32(entry, 0)))
    return ",".join(algos) or "none"


def scheme_forensic(pid, value):
    """Human-readable dump of signer signed_data structures (forensic only)."""
    parts = []
    try:
        signers, _ = rdlen(value, 0)
        off = 0
        while off < len(signers):
            signer, off = rdlen(signers, off)
            sd, o = rdlen(signer, 0)
            sd_end_in_signer = o
            dig_blob, o = rdlen(sd, 0)
            cert_blob, o = rdlen(sd, o)
            ncerts = count_lp_items(cert_blob)
            algos = digest_algos(dig_blob)
            if pid == 0x7109871A:
                attr_blob, o = rdlen(sd, o)
                parts.append("v2[algos={} certs={} attrs={} sd_trailing={}]".format(
                    algos, ncerts, parse_attr_list(attr_blob), len(sd) - o))
            else:
                mn = u32(sd, o)
                mx = u32(sd, o + 4)
                o += 8
                attr_blob, o = rdlen(sd, o)
                smn = u32(signer, sd_end_in_signer)
                smx = u32(signer, sd_end_in_signer + 4)
                parts.append("v3[algos={} certs={} sd_min={} sd_max={} signer_min={} signer_max={} attrs={} sd_trailing={}]".format(
                    algos, ncerts, mn, mx, smn, smx, parse_attr_list(attr_blob), len(sd) - o))
    except Exception as exc:
        parts.append("parse-error:{}".format(exc))
    return ";".join(parts)


def chunked_digest_variant(data, block_start, block_end, cd_off, eocd_pos, presec_zeros=0, per_section=False):
    eocd_mod = bytearray(data[eocd_pos:])
    struct.pack_into("<I", eocd_mod, 16, block_start)
    sections = [
        bytes(data[:block_start - presec_zeros]),
        bytes(data[block_end:cd_off]),
        bytes(data[cd_off:eocd_pos]),
        bytes(eocd_mod),
    ]
    chunk_hashes = []

    def feed(chunk):
        chunk_hashes.append(hashlib.sha256(
            b"\xa5" + struct.pack("<I", len(chunk)) + chunk).digest())

    if per_section:
        for sec in sections:
            for off in range(0, len(sec), CHUNK):
                feed(sec[off:off + CHUNK])
    else:
        stream = b"".join(sections)
        for off in range(0, len(stream), CHUNK):
            feed(stream[off:off + CHUNK])
    return hashlib.sha256(
        b"\x5a" + struct.pack("<I", len(chunk_hashes)) + b"".join(chunk_hashes)
    ).digest()


def parse_apk(data):
    eocd_pos = data.rfind(b"PK\x05\x06")
    if eocd_pos < 0:
        raise ValueError("EOCD not found")
    comment_len = struct.unpack_from("<H", data, eocd_pos + 20)[0]
    if eocd_pos + 22 + comment_len != len(data):
        raise ValueError("EOCD is not the last record (unexpected trailing data)")
    if data.find(b"PK\x06\x06") != -1 or data.find(b"PK\x06\x07") != -1:
        raise ValueError("ZIP64 EOCD present; refusing to normalize")
    cd_size = u32(data, eocd_pos + 12)
    cd_off = u32(data, eocd_pos + 16)
    if cd_off == 0xFFFFFFFF or cd_size == 0xFFFFFFFF:
        raise ValueError("ZIP64 sizes present; refusing to normalize")
    if cd_off + cd_size != eocd_pos:
        raise ValueError("central directory does not end where EOCD starts")
    footer = data[cd_off - 24:cd_off]
    block_size = u64(footer, 0)
    if footer[8:] != b"APK Sig Block 42":
        raise ValueError("signing block magic mismatch")
    block_start = cd_off - block_size - 8
    if block_start < 0 or u64(data, block_start) != block_size:
        raise ValueError("signing block header/footer size mismatch")
    pairs = []
    pos = block_start + 8
    end = cd_off - 24
    while pos < end:
        plen = u64(data, pos)
        pid = u32(data, pos + 8)
        if plen < 4 or pos + 8 + plen > end:
            raise ValueError("malformed signing block pair")
        pairs.append((pid, bytes(data[pos:pos + 8 + plen])))
        pos += 8 + plen
    if pos != end:
        raise ValueError("signing block pairs do not end at the footer")
    return {
        "eocd_pos": eocd_pos,
        "cd_off": cd_off,
        "cd_size": cd_size,
        "block_start": block_start,
        "block_end": cd_off,
        "pairs": pairs,
    }


def main():
    if len(sys.argv) != 2:
        print("usage: normalize_apk.py <apk>", file=sys.stderr)
        return 2
    path = sys.argv[1]
    data = open(path, "rb").read()
    info = parse_apk(data)
    pairs = info["pairs"]
    pair_ids = ",".join(hex(pid) for pid, _ in pairs)

    # Forensic: trailing zero run right before the signing block.
    zeros = 0
    i = info["block_start"] - 1
    while i >= 0 and data[i] == 0:
        zeros += 1
        i -= 1

    # Forensic: stored digests from the v2 and v3 scheme blocks.
    stored = {}
    for pid, raw in pairs:
        value = raw[12:]
        if pid in (0x7109871A, 0xF05368C0):
            try:
                for signer_digests in digests_in_scheme_block(value):
                    if STD_SHA256_ALGO in signer_digests:
                        stored[pid] = signer_digests[STD_SHA256_ALGO]
            except Exception as exc:  # forensic only, never fatal here
                print(f"FORENSIC digests parse failed for {hex(pid)}: {exc}")

    def recomputed(buf, inf):
        return chunked_digest(
            buf, inf["block_start"], inf["block_end"], inf["cd_off"], inf["eocd_pos"]
        )

    digest_before = recomputed(data, info)
    match_before = {
        hex(pid): (digest_before == digest)
        for pid, digest in stored.items()
    }
    print(
        "FORENSIC block_start={} cd_off={} eocd_pos={} pairs={} "
        "pre_block_zeros={} digest_match_before={}".format(
            info["block_start"], info["cd_off"], info["eocd_pos"],
            pair_ids, zeros, match_before,
        )
    )
    # Extended forensic dump as a workflow annotation (visible via API).
    try:
        eocd_comment_len = struct.unpack_from("<H", data, info["eocd_pos"] + 20)[0]
        eocd_count = struct.unpack_from("<H", data, info["eocd_pos"] + 10)[0]
        block_total = info["block_end"] - info["block_start"]
        scheme_dump = " ".join(
            scheme_forensic(pid, raw[12:]) for pid, raw in pairs
            if pid in (0x7109871A, 0xF05368C0))
        model = "spec-per-segment"
        if stored and not all(match_before.values()):
            for label, kwargs in (
                ("per-section", {"per_section": True}),
                ("no-preblock-zeros", {"presec_zeros": zeros}),
            ):
                alt = chunked_digest_variant(
                    data, info["block_start"], info["block_end"],
                    info["cd_off"], info["eocd_pos"], **kwargs)
                if all(alt == d for d in stored.values()):
                    model = label
                    break
            else:
                model = "none"
        notice = (
            "pairs={} block_total={} block_start_mod4096={} pre_block_zeros={} "
            "cd_entries={} eocd_comment={} digest_model_match={} {}"
        ).format(
            pair_ids, block_total, info["block_start"] % 4096, zeros,
            eocd_count, eocd_comment_len, model, scheme_dump)
        print("::notice title=APK signing forensic::" + notice.replace("%", "%25"))
    except Exception as exc:
        print("::warning title=APK signing forensic failed::" + str(exc).replace("%", "%25"))

    kept = [(pid, raw) for pid, raw in pairs if pid != VERITY_PADDING_BLOCK_ID]
    removed = len(pairs) - len(kept)
    if removed == 0:
        print("FORENSIC no verity padding pair present; APK left unchanged")
        return 0

    body = b"".join(raw for _, raw in kept)
    new_total = 8 + len(body) + 24
    new_block = struct.pack("<Q", new_total - 8) + body + struct.pack(
        "<Q", new_total - 8
    ) + b"APK Sig Block 42"
    removed_bytes = info["block_end"] - info["block_start"] - len(new_block)
    if removed_bytes <= 0:
        print("FORENSIC padding pair removal would not shrink the APK; aborting")
        return 1

    out = bytearray()
    out += data[:info["block_start"]]
    out += new_block
    out += data[info["block_end"]:]

    new_eocd_pos = info["eocd_pos"] - removed_bytes
    struct.pack_into("<I", out, new_eocd_pos + 16, info["cd_off"] - removed_bytes)

    # Re-parse the result and prove the signed content digest is unchanged.
    info_after = parse_apk(bytes(out))
    digest_after = recomputed(bytes(out), info_after)
    if digest_after != digest_before:
        print("FORENSIC digest changed after normalization; aborting")
        return 1
    match_after = {
        hex(pid): (digest_after == digest) for pid, digest in stored.items()
    }
    print(
        "FORENSIC stripped {} padding pair(s), removed {} bytes; "
        "digest_match_after={}".format(removed, removed_bytes, match_after)
    )

    tmp_path = path + ".normalized"
    with open(tmp_path, "wb") as fh:
        fh.write(out)
    os.replace(tmp_path, path)
    print(f"FORENSIC normalized APK written: {path} ({len(out)} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main())

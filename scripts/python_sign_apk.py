#!/usr/bin/env python3
"""Sign an (already zipaligned) unsigned APK with hand-built V1+V2+V3 blocks.

This produces the layout older apksig versions (and tools bundling them,
e.g. MT Manager's signer) emit: plain v2 + v3 scheme pairs in the APK
Signing Block, NO verity padding pair, NO zero padding before the block,
empty EOCD comment. Some OEM native verifiers reject APKs signed by
modern apksig even after the padding pair is stripped, while accepting
old-style blocks, so this signer exists to A/B that difference.

V1 (JAR) signing builds META-INF/MANIFEST.MF, CERT.SF and CERT.RSA
(PKCS#7 detached signature) from scratch. V2/V3 signing computes the
standard chunked SHA-256 content digest and RSA-PKCS#1 signings of the
signed_data structures. The key comes from a PKCS12 keystore.
"""

import argparse
import base64
import binascii
import hashlib
import os
import struct
import sys
import zipfile
import zlib

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding as asym_padding
from cryptography.hazmat.primitives.serialization import pkcs12, pkcs7

ALGO_SHA256_RSA = 0x0103
V2_BLOCK_ID = 0x7109871A
V3_BLOCK_ID = 0xF05368C0
STRIPPING_PROTECTION_ATTR_ID = 0xBEEFF00D
CHUNK = 1 << 20
V3_MIN_SDK = 28
INT_MAX = 2147483647
SIGNER_NAME = "CERT"


def lp(blob):
    return struct.pack("<I", len(blob)) + blob


def wrap_manifest_line(line):
    """Wrap a manifest logical line (bytes, no CRLF) at 70 bytes."""
    out = []
    first = True
    data = line
    while True:
        limit = 70 if first else 69
        if len(data) <= limit:
            prefix = b"" if first else b" "
            out.append(prefix + data)
            break
        prefix = b"" if first else b" "
        out.append(prefix + data[:limit])
        data = data[limit:]
        first = False
    return b"\r\n".join(out) + b"\r\n"


def build_manifest(sections):
    """sections: list of (name_bytes_unwrapped_value, section_digest_b64_or_None).

    Returns (manifest_bytes, {name: section_bytes}).
    """
    main = wrap_manifest_line(b"Manifest-Version: 1.0")
    main += wrap_manifest_line(b"Created-By: LiveTGProxy PythonSignApk")
    main += b"\r\n"
    parts = [main]
    section_bytes = {}
    for name, digest_b64 in sections:
        sec = wrap_manifest_line(b"Name: " + name)
        if digest_b64 is not None:
            sec += wrap_manifest_line(b"SHA-256-Digest: " + digest_b64)
        sec += b"\r\n"
        section_bytes[name] = sec
        parts.append(sec)
    return b"".join(parts), section_bytes


def chunked_sha256(segments):
    """apksig chunked SHA-256 over segments: each segment split into 1 MB
    chunks; chunk digest = SHA256(0xa5 || u32le(len) || chunk); final =
    SHA256(0x5a || u32le(chunk_count) || concatenated chunk digests)."""
    chunk_hashes = []
    for sec in segments:
        for off in range(0, len(sec), CHUNK):
            chunk = sec[off:off + CHUNK]
            chunk_hashes.append(hashlib.sha256(
                b"\xa5" + struct.pack("<I", len(chunk)) + chunk).digest())
    return hashlib.sha256(
        b"\x5a" + struct.pack("<I", len(chunk_hashes)) + b"".join(chunk_hashes)
    ).digest()


def parse_zip(data):
    eocd_pos = data.rfind(b"PK\x05\x06")
    if eocd_pos < 0:
        raise ValueError("EOCD not found")
    if data.find(b"PK\x06\x06") != -1 or data.find(b"PK\x06\x07") != -1:
        raise ValueError("ZIP64 input not supported")
    comment_len = struct.unpack_from("<H", data, eocd_pos + 20)[0]
    if eocd_pos + 22 + comment_len != len(data):
        raise ValueError("EOCD is not the last record")
    cd_size, cd_off = struct.unpack_from("<II", data, eocd_pos + 12)
    count = struct.unpack_from("<H", data, eocd_pos + 10)[0]
    if cd_off + cd_size != eocd_pos:
        raise ValueError("CD does not end at EOCD")
    records = []
    pos = cd_off
    for _ in range(count):
        if data[pos:pos + 4] != b"PK\x01\x02":
            raise ValueError("bad CD record signature")
        fields = struct.unpack_from("<HHHHHHIIIHHHHHII", data, pos + 4)
        (ver_made, ver_need, flags, method, mtime, mdate, crc, csize, usize,
         nlen, elen, clen, disk, iattr, eattr, lfh_off) = fields
        name = bytes(data[pos + 46:pos + 46 + nlen])
        raw_len = 46 + nlen + elen + clen
        records.append({
            "raw": bytes(data[pos:pos + raw_len]),
            "name": name,
            "flags": flags, "method": method, "mtime": mtime, "mdate": mdate,
            "crc": crc, "csize": csize, "usize": usize, "lfh_off": lfh_off,
            "ver_made": ver_made, "ver_need": ver_need,
        })
        pos += raw_len
    if pos != cd_off + cd_size:
        raise ValueError("CD records do not fill the CD")
    return {
        "eocd_pos": eocd_pos, "cd_off": cd_off, "cd_size": cd_size,
        "count": count, "records": records,
        "comment": bytes(data[eocd_pos + 22:]),
    }


def make_lfh(name, data_deflated, crc, usize, time_date, flags, method=8, extra=b""):
    mtime, mdate = time_date
    header = struct.pack(
        "<IHHHHHIIIHH",
        0x04034B50, 20, flags, method, mtime, mdate, crc,
        len(data_deflated), usize, len(name), len(extra),
    )
    return header + name + extra + data_deflated


def make_cd_record(template_raw, name, crc, csize, usize, lfh_off, method=8):
    rec = bytearray(template_raw[:46])
    struct.pack_into("<H", rec, 10, method)          # method
    struct.pack_into("<I", rec, 16, crc)
    struct.pack_into("<I", rec, 20, csize)
    struct.pack_into("<I", rec, 24, usize)
    struct.pack_into("<H", rec, 28, len(name))
    struct.pack_into("<H", rec, 30, 0)          # extra len
    struct.pack_into("<H", rec, 32, 0)          # comment len
    struct.pack_into("<I", rec, 42, lfh_off)
    return bytes(rec) + name


def deflate_raw(data):
    comp = zlib.compressobj(6, zlib.DEFLATED, -15)
    return comp.compress(data) + comp.flush()


def rsa_sign(key, data):
    return key.sign(data, asym_padding.PKCS1v15(), hashes.SHA256())


def build_scheme_block(scheme, content_digest, cert_der, pubkey_der, sign_fn,
                       v3_old=False, v3_min_sdk=V3_MIN_SDK, v2_trailing_u32=False):
    digests_seq = lp(struct.pack("<I", ALGO_SHA256_RSA) + lp(content_digest))
    certs_seq = lp(cert_der)
    if scheme == 2:
        attr_pair = struct.pack("<II", STRIPPING_PROTECTION_ATTR_ID, 3)
        attrs = lp(attr_pair)
        signed_data = lp(digests_seq) + lp(certs_seq) + lp(attrs)
        if v2_trailing_u32:
            signed_data += struct.pack("<I", 0)
        signature = sign_fn(signed_data)
        signatures_seq = lp(struct.pack("<I", ALGO_SHA256_RSA) + lp(signature))
        signer = lp(signed_data) + lp(signatures_seq) + lp(pubkey_der)
        block_id = V2_BLOCK_ID
    else:
        if v3_old:
            # Pre-rotation v3 format (apksig <= 7.2 era): no min/max SDK
            # fields in signed_data or in the signer entry.
            signed_data = lp(digests_seq) + lp(certs_seq) + lp(b"")
            signature = sign_fn(signed_data)
            signatures_seq = lp(struct.pack("<I", ALGO_SHA256_RSA) + lp(signature))
            signer = lp(signed_data) + lp(signatures_seq) + lp(pubkey_der)
        else:
            signed_data = (
                lp(digests_seq) + lp(certs_seq)
                + struct.pack("<II", v3_min_sdk, INT_MAX)
                + struct.pack("<I", 0)
            )
            signature = sign_fn(signed_data)
            signatures_seq = lp(struct.pack("<I", ALGO_SHA256_RSA) + lp(signature))
            signer = (
                lp(signed_data)
                + struct.pack("<II", v3_min_sdk, INT_MAX)
                + lp(signatures_seq)
                + lp(pubkey_der)
            )
        block_id = V3_BLOCK_ID
    value = lp(lp(signer))
    pair = struct.pack("<Q", len(value) + 4) + struct.pack("<I", block_id) + value
    return pair


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--input", required=True)
    parser.add_argument("--output", required=True)
    parser.add_argument("--keystore", required=True)
    parser.add_argument("--password-env", default="RELEASE_STORE_PASSWORD")
    parser.add_argument("--v3-format", choices=["new", "old"], default="new")
    parser.add_argument("--schemes", choices=["v1v2v3", "v1v2"], default="v1v2v3")
    parser.add_argument("--align-block-start", action="store_true",
                        help="zero-pad before the signing block to a 4096 boundary")
    parser.add_argument("--padding-pair", action="store_true",
                        help="add verity padding pair so block size is a 4096 multiple")
    parser.add_argument("--store-meta", action="store_true",
                    help="write META-INF signature entries STORED (method 0) instead of deflated")
    parser.add_argument("--v2-trailing-u32", action="store_true",
                        help="append trailing u32(0) to v2 signed_data (modern apksig)")
    parser.add_argument("--v3-min-sdk", type=int, default=V3_MIN_SDK)
    args = parser.parse_args()

    password = os.environ[args.password_env].encode()
    ks_data = open(args.keystore, "rb").read()
    key, cert, _extra = pkcs12.load_key_and_certificates(ks_data, password)
    if key is None or cert is None:
        raise ValueError("no key/cert in keystore")
    cert_der = cert.public_bytes(serialization.Encoding.DER)
    pubkey_der = cert.public_key().public_bytes(
        serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)

    data = open(args.input, "rb").read()
    zinfo = parse_zip(data)
    records = zinfo["records"]
    names = [r["name"] for r in records]
    for n in names:
        upper = n.upper()
        if upper.startswith(b"META-INF/") and (
                upper.endswith((b".SF", b".RSA", b".DSA", b".EC"))
                or upper == b"META-INF/MANIFEST.MF"):
            raise ValueError(f"input already has JAR signature file {n!r}")
    footer = data[zinfo["cd_off"] - 24:zinfo["cd_off"]]
    if len(footer) == 24 and footer[8:] == b"APK Sig Block 42":
        raise ValueError("input already has an APK signing block")

    # ---- V1: build META-INF entries -------------------------------------
    zin = zipfile.ZipFile(args.input)
    sections = []
    for r in records:
        content = zin.read(r["name"].decode("utf-8", "surrogateescape"))
        digest = base64.b64encode(hashlib.sha256(content).digest())
        sections.append((r["name"], digest))
    manifest_bytes, section_map = build_manifest(sections)

    sf_main = wrap_manifest_line(b"Signature-Version: 1.0")
    sf_main += wrap_manifest_line(b"Created-By: LiveTGProxy PythonSignApk")
    sf_main += wrap_manifest_line(
        b"SHA-256-Digest-Manifest: "
        + base64.b64encode(hashlib.sha256(manifest_bytes).digest()))
    sf_main += b"\r\n"
    sf_parts = [sf_main]
    for name, _digest in sections:
        sec = wrap_manifest_line(b"Name: " + name)
        sec += wrap_manifest_line(
            b"SHA-256-Digest: "
            + base64.b64encode(hashlib.sha256(section_map[name]).digest()))
        sec += b"\r\n"
        sf_parts.append(sec)
    sf_bytes = b"".join(sf_parts)

    builder = (pkcs7.PKCS7SignatureBuilder()
               .set_data(sf_bytes)
               .add_signer(cert, key, hashes.SHA256()))
    opts = [pkcs7.PKCS7Options.Binary]
    if hasattr(pkcs7.PKCS7Options, "DetachedSignature"):
        opts.append(pkcs7.PKCS7Options.DetachedSignature)
    rsa_block = builder.sign(serialization.Encoding.DER, opts)

    meta_entries = [
        (b"META-INF/MANIFEST.MF", manifest_bytes),
        (f"META-INF/{SIGNER_NAME}.SF".encode(), sf_bytes),
        (f"META-INF/{SIGNER_NAME}.RSA".encode(), rsa_block),
    ]

    flags = records[0]["flags"] if records else 0x0800
    time_date = (records[0]["mtime"], records[0]["mdate"]) if records else (0, 0x21)
    entries_section = bytearray(data[:zinfo["cd_off"]])
    new_cd_records = []
    for name, content in meta_entries:
        compressed = content if args.store_meta else deflate_raw(content)
        crc = binascii.crc32(content) & 0xFFFFFFFF
        lfh_off = len(entries_section)
        meta_method = 0 if args.store_meta else 8
        meta_extra = b""
        if meta_method == 0:
            # Stored entries must be data-aligned (zipalign -c): pad the
            # local extra field so entry data starts on a 4-byte boundary.
            meta_extra = b"\0" * ((-(len(entries_section) + 30 + len(name))) % 4)
        entries_section += make_lfh(
            name, compressed, crc, len(content), time_date, flags, meta_method, meta_extra)
        new_cd_records.append(make_cd_record(
            records[0]["raw"], name, crc, len(compressed), len(content), lfh_off, meta_method))

    if args.align_block_start:
        entries_section += b"\0" * ((-len(entries_section)) % 4096)
    cd_bytes = b"".join(r["raw"] for r in records) + b"".join(new_cd_records)
    block_start = len(entries_section)
    new_count = len(records) + len(meta_entries)

    def make_eocd(cd_offset):
        return (
            b"PK\x05\x06"
            + struct.pack("<HHHHIIH", 0, 0, new_count, new_count,
                          len(cd_bytes), cd_offset, len(zinfo["comment"]))
            + zinfo["comment"]
        )

    digest = chunked_sha256([bytes(entries_section), cd_bytes, make_eocd(block_start)])

    sign_fn = lambda blob: rsa_sign(key, blob)  # noqa: E731
    v2_pair = build_scheme_block(
        2, digest, cert_der, pubkey_der, sign_fn,
        v2_trailing_u32=args.v2_trailing_u32)
    block_body = v2_pair
    if args.schemes == "v1v2v3":
        v3_pair = build_scheme_block(
            3, digest, cert_der, pubkey_der, sign_fn,
            v3_old=(args.v3_format == "old"), v3_min_sdk=args.v3_min_sdk)
        block_body += v3_pair
    if args.padding_pair:
        total_wo = 8 + len(block_body) + 24
        pad = (-total_wo) % 4096
        if pad:
            if pad < 12:
                pad += 4096
            block_body += (
                struct.pack("<Q", pad - 8)
                + struct.pack("<I", 0x42726577)
                + b"\0" * (pad - 12)
            )
    block_total = 8 + len(block_body) + 24
    block = (
        struct.pack("<Q", block_total - 8)
        + block_body
        + struct.pack("<Q", block_total - 8)
        + b"APK Sig Block 42"
    )

    final = bytes(entries_section) + block + cd_bytes + make_eocd(block_start + block_total)
    with open(args.output, "wb") as fh:
        fh.write(final)
    print(
        "::notice title=Old-style Python signing::"
        f"in={len(data)} out={len(final)} entries={new_count} "
        f"block_start={block_start} (mod4096={block_start % 4096}) "
        f"block_total={block_total} digest={digest.hex()}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())

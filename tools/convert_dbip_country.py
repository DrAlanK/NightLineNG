#!/usr/bin/env python3
"""Convert the DB-IP Lite country CSV to NightLineNG's offline table.

Source (CC BY 4.0, attribution required): DB-IP IP to Country Lite,
https://db-ip.com/db/download/ip-to-country-lite -- CSV rows are
ip_start,ip_end,country per https://db-ip.com/db/format/ip-to-country-lite/csv.html
The CI job downloads one pinned monthly file, checks it against the SHA-1
DB-IP published for that release, and only then runs this script. This
script itself touches no network.

Output, all big-endian (reader: data/network/OfflineCountry.kt):
  4s magic "NLGC", u8 version 1, u32 month YYYYMM, u32 IPv4 count,
  u32 IPv6 count, then sorted non-overlapping records:
  IPv4 start(4) end(4) code(2), IPv6 start(16) end(16) code(2).

Malformed input fails the build rather than shipping a partial table:
wrong field count, unparseable address, mixed versions in one row, an end
before its start, or a code that is not two ASCII letters. "ZZ" (unknown)
rows are dropped. Overlaps, if a release ever contains any, are resolved
deterministically in favour of the later-starting range, and adjacent
ranges with the same code are merged.
"""

import csv
import gzip
import ipaddress
import re
import struct
import sys

CODE = re.compile(r"^[A-Z]{2}$")


def read_rows(path):
    tables = {4: [], 6: []}
    opener = gzip.open if path.endswith(".gz") else open
    with opener(path, "rt", encoding="utf-8", newline="") as handle:
        for number, row in enumerate(csv.reader(handle), start=1):
            if not row or all(not field.strip() for field in row):
                continue
            if len(row) != 3:
                raise SystemExit(f"row {number}: expected 3 fields, got {len(row)}")
            first, last, code = (field.strip() for field in row)
            code = code.upper()
            if not CODE.match(code):
                raise SystemExit(f"row {number}: country is not two letters: {code!r}")
            try:
                start = ipaddress.ip_address(first)
                end = ipaddress.ip_address(last)
            except ValueError as error:
                raise SystemExit(f"row {number}: {error}")
            if start.version != end.version:
                raise SystemExit(f"row {number}: mixed IP versions")
            if int(end) < int(start):
                raise SystemExit(f"row {number}: end before start")
            if code == "ZZ":
                continue
            tables[start.version].append((int(start), int(end), code))
    return tables


def flatten(ranges):
    out = []
    for start, end, code in sorted(ranges):
        while out and start <= out[-1][1]:
            prev_start, _prev_end, prev_code = out[-1]
            if start <= prev_start:
                out.pop()
            else:
                out[-1] = (prev_start, start - 1, prev_code)
                break
        if out and out[-1][2] == code and out[-1][1] + 1 == start:
            out[-1] = (out[-1][0], end, code)
        else:
            out.append((start, end, code))
    return out


def encode(ranges, width):
    blob = bytearray()
    for start, end, code in ranges:
        blob += start.to_bytes(width, "big")
        blob += end.to_bytes(width, "big")
        blob += code.encode("ascii")
    return bytes(blob)


def main(argv):
    if len(argv) != 4:
        raise SystemExit("usage: convert_dbip_country.py <csv[.gz]> <YYYYMM> <output.bin>")
    source, month_text, output = argv[1], argv[2], argv[3]
    if not re.match(r"^\d{6}$", month_text) or not 1 <= int(month_text[4:]) <= 12:
        raise SystemExit(f"month must be YYYYMM: {month_text!r}")
    tables = read_rows(source)
    v4 = flatten(tables[4])
    v6 = flatten(tables[6])
    # A Lite release has hundreds of thousands of rows; a tiny table means a
    # truncated or wrong download, not a database to ship.
    if len(v4) < 50000 or len(v6) < 10000:
        raise SystemExit(f"implausibly small table: ipv4={len(v4)} ipv6={len(v6)}")
    blob = (
        struct.pack(">4sBIII", b"NLGC", 1, int(month_text), len(v4), len(v6))
        + encode(v4, 4)
        + encode(v6, 16)
    )
    with open(output, "wb") as handle:
        handle.write(blob)
    print(f"country.bin: month={month_text} ipv4={len(v4)} ipv6={len(v6)} bytes={len(blob)}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))

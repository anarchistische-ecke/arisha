#!/usr/bin/env python3
"""Wait for a unicast IPv4 address to appear on a local interface."""

import argparse
from ipaddress import AddressValueError, IPv4Address
import json
import subprocess
import sys
import time


def address_present(address: str, timeout: float) -> bool:
    result = subprocess.run(
        ["ip", "-j", "-4", "address", "show"],
        check=True,
        capture_output=True,
        text=True,
        timeout=timeout,
    )
    interfaces = json.loads(result.stdout)
    if not isinstance(interfaces, list):
        raise ValueError("malformed interface list")
    for interface in interfaces:
        if not isinstance(interface, dict):
            raise ValueError("malformed interface entry")
        addrs = interface.get("addr_info", [])
        if not isinstance(addrs, list):
            raise ValueError("malformed addr_info")
        for info in addrs:
            if not isinstance(info, dict):
                raise ValueError("malformed addr_info entry")
            if info.get("family") != "inet" or info.get("local") != address:
                continue
            if info.get("tentative") or info.get("dadfailed"):
                continue
            return True
    return False


def wait_for_address(address: str, timeout: float) -> bool:
    deadline = time.monotonic() + timeout
    while True:
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            return False
        probe = min(2.0, remaining)
        try:
            if address_present(address, probe):
                return True
        except subprocess.TimeoutExpired:
            pass
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            return False
        time.sleep(min(1.0, remaining))


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("address", help="unicast IPv4 address")
    parser.add_argument("--timeout", type=int, default=60)
    args = parser.parse_args(argv)
    try:
        address = IPv4Address(args.address)
    except AddressValueError:
        parser.error("address must be a unicast IPv4 literal")
    if address.is_unspecified or address.is_multicast or address == IPv4Address("255.255.255.255"):
        parser.error("address must be a unicast IPv4 literal")
    if args.timeout <= 0:
        parser.error("--timeout must be positive")

    try:
        ok = wait_for_address(str(address), args.timeout)
    except (OSError, subprocess.CalledProcessError, ValueError) as exc:
        print(f"wait_for_bind_address: {exc}", file=sys.stderr)
        return 1
    if not ok:
        print(f"wait_for_bind_address: {address} was not assigned within {args.timeout} seconds", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())

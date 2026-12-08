#!/usr/bin/env python3
"""Virtual RC car: a BLE peripheral that speaks the real car's GATT profile.

Runs on the Mac (CoreBluetooth via `bless`) and advertises as an AJ1/AR1 model,
so the phone app connects to it exactly like the real car -- no car needed for
protocol-level end-to-end tests.

Usage:
    build/ble-sim-venv/bin/python tools/virtual_car_ble.py
    build/ble-sim-venv/bin/python tools/virtual_car_ble.py --wedge-step 1400 --wedge-action drop

Options:
    --name NAME          advertised name (default AJ1-SIM0001)
    --wedge-step N      per-tick steer/throttle jump that wedges the real car
                        (default 0 = never wedge, pure simulator)
    --wedge-action A    log | drop   (drop stops the peripheral -> phone disconnects)

Protocol (see docs/REVERSE-ENGINEERING.md):
    char ffe4 (write)   command frames: 20 01, 10 04, 10 05, 21 01 xx
    char ffe5 (notify)  status frames:  20 .., A0 .., A1 01 xx, 90 04 .., 90 05 ..
    char ffe3 (write)   3-byte drive frames at ~50 Hz
    char ffe6 (write)   light on/off
    char 2a19 (notify)  battery percent
"""
import argparse
import asyncio
import time

from bless import (
    BlessServer,
    GATTAttributePermissions,
    GATTCharacteristicProperties,
)

SERVICE = "4fbbffe0-c59c-478d-bb99-d6e06367e344"
CHAR_DRIVE = "4fbbffe3-c59c-478d-bb99-d6e06367e344"
CHAR_COMMAND = "4fbbffe4-c59c-478d-bb99-d6e06367e344"
CHAR_STATUS = "4fbbffe5-c59c-478d-bb99-d6e06367e344"
CHAR_LIGHT = "4fbbffe6-c59c-478d-bb99-d6e06367e344"
CHAR_BATTERY = "00002a19-0000-1000-8000-00805f9b34fb"

WRITE = GATTCharacteristicProperties.write | GATTCharacteristicProperties.notify
READ_WRITE = (
    GATTCharacteristicProperties.read
    | GATTCharacteristicProperties.write
    | GATTCharacteristicProperties.notify
)
PERMS = GATTAttributePermissions.readable | GATTAttributePermissions.writeable


def hexs(data):
    return " ".join("%02x" % b for b in data)


def decode_drive(frame):
    """12-bit steering + 12-bit throttle, the layout the firmware parses."""
    if len(frame) != 3:
        return None
    steer = (frame[0] << 4) | ((frame[1] >> 4) & 0x0F)
    throttle = ((frame[1] & 0x0F) << 8) | frame[2]
    return steer, throttle


class VirtualCar:
    def __init__(self, args):
        self.args = args
        self.server = BlessServer(name=args.name)
        self.server.read_request_func = self.on_read
        self.server.write_request_func = self.on_write
        self.replies = asyncio.Queue()
        self.last_drive = None
        self.wedged = False
        self.frames = 0
        self.started = time.monotonic()
        self.frame_window = 0
        self.window_start = time.monotonic()
        self.battery = 92

    # ------------------------------------------------------------- GATT callbacks
    async def on_read(self, characteristic, **kwargs):
        value = characteristic.value or b""
        print("[read ] %s -> %s" % (characteristic.uuid, hexs(value)))
        return value

    async def on_write(self, characteristic, value, **kwargs):
        uuid = str(characteristic.uuid).lower()
        data = bytes(value) if value else b""
        if uuid == CHAR_DRIVE:
            self.on_drive(data)
        elif uuid == CHAR_COMMAND:
            print("[cmd  ] %s" % hexs(data))
            self.on_command(data)
        elif uuid == CHAR_LIGHT:
            print("[light] %s" % hexs(data))
        else:
            print("[write] %s %s" % (uuid, hexs(data)))

    def on_command(self, data):
        if data[:2] == b"\x20\x01":
            self.replies.put_nowait(bytes([0x20, 0x01]))
        elif data[:1] == b"\x10":
            if data[1:2] == b"\x04":
                self.replies.put_nowait(bytes([0x90, 0x04, 0x0F, 1, 2, 3, 4]))
            elif data[1:2] == b"\x05":
                self.replies.put_nowait(bytes([0x90, 0x05]) + b"SIM12345")
        elif data[:2] == b"\x21\x01":
            self.replies.put_nowait(bytes([0xA1, 0x01, data[2] if len(data) > 2 else 0]))
        else:
            self.replies.put_nowait(bytes([0xA0, 0x01, 0x00]))

    def on_drive(self, frame):
        decoded = decode_drive(frame)
        if decoded is None:
            print("[drive] bad frame %s" % hexs(frame))
            return
        self.frames += 1
        self.frame_window += 1
        steer, throttle = decoded
        if self.last_drive is not None:
            d = max(abs(steer - self.last_drive[0]), abs(throttle - self.last_drive[1]))
            if self.args.wedge_step and d >= self.args.wedge_step and not self.wedged:
                self.wedged = True
                print(
                    "[WEDGE] step=%d (steer %d->%d, thr %d->%d) frame %s"
                    % (d, self.last_drive[0], steer, self.last_drive[1], throttle, hexs(frame))
                )
                if self.args.wedge_action == "drop":
                    asyncio.get_running_loop().create_task(self.drop())
        self.last_drive = (steer, throttle)
        now = time.monotonic()
        if now - self.window_start >= 1.0:
            rate = self.frame_window / (now - self.window_start)
            print(
                "[drive] %.1f Hz  steer=%d throttle=%d  frames=%d%s"
                % (rate, steer, throttle, self.frames, "  WEDGED" if self.wedged else "")
            )
            self.frame_window = 0
            self.window_start = now

    async def drop(self):
        await asyncio.sleep(0.5)
        print("[WEDGE] stopping peripheral (phone will disconnect)")
        await self.server.stop()

    # --------------------------------------------------------------- house-keeping
    async def notify(self, char_uuid, data):
        char = self.server.get_characteristic(char_uuid)
        if char is None:
            return
        char.value = bytearray(data)
        await self.server.update_value(SERVICE, char_uuid)

    async def notifier(self):
        while True:
            reply = await self.replies.get()
            try:
                await self.notify(CHAR_STATUS, reply)
            except Exception as exc:  # noqa: BLE001 - keep the simulator alive
                print("[notify] failed: %r" % exc)
            print("[stat ] -> %s" % hexs(reply))

    async def battery_loop(self):
        while True:
            await asyncio.sleep(5)
            self.battery = max(0, self.battery - 1)
            try:
                await self.notify(CHAR_BATTERY, bytes([self.battery]))
            except Exception as exc:  # noqa: BLE001
                print("[batt ] failed: %r" % exc)

    async def run(self):
        await self.server.add_new_service(SERVICE)
        await self.server.add_new_characteristic(
            SERVICE, CHAR_DRIVE, WRITE, None, PERMS
        )
        await self.server.add_new_characteristic(
            SERVICE, CHAR_COMMAND, WRITE, None, PERMS
        )
        await self.server.add_new_characteristic(
            SERVICE, CHAR_STATUS, WRITE, None, PERMS
        )
        await self.server.add_new_characteristic(
            SERVICE, CHAR_LIGHT, READ_WRITE, b"\x00", PERMS
        )
        await self.server.add_new_characteristic(
            SERVICE, CHAR_BATTERY, WRITE, bytes([self.battery]), PERMS
        )
        await self.server.start()
        print("[sim  ] advertising as %r" % self.args.name)
        print("[sim  ] service %s" % SERVICE)
        await asyncio.gather(self.notifier(), self.battery_loop())


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--name", default="AJ1-SIM0001")
    parser.add_argument("--wedge-step", type=int, default=0)
    parser.add_argument("--wedge-action", choices=["log", "drop"], default="log")
    args = parser.parse_args()
    asyncio.run(VirtualCar(args).run())


if __name__ == "__main__":
    main()

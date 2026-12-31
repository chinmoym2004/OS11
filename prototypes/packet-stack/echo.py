#!/usr/bin/env python3
"""TCP and UDP echo on this computer's loopback, which an emulator reaches as 10.0.2.2.

Usage: echo.py <port>. It stops by itself after an hour.
"""
import asyncio
import sys


async def tcp(reader, writer):
    while data := await reader.read(65536):
        writer.write(data)
        await writer.drain()
    writer.close()


class Udp(asyncio.DatagramProtocol):
    def connection_made(self, transport):
        self.transport = transport

    def datagram_received(self, data, addr):
        self.transport.sendto(data, addr)


async def main(port):
    await asyncio.start_server(tcp, "127.0.0.1", port)
    await asyncio.get_running_loop().create_datagram_endpoint(Udp, local_addr=("127.0.0.1", port))
    await asyncio.sleep(3600)


asyncio.run(main(int(sys.argv[1])))

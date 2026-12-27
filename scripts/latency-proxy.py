#!/usr/bin/env python3
"""Un proxy TCP che aggiunge latenza e limita la banda.

Mette un ritardo fisso tra il client e il database, per misurare Deer Client
come se il server fosse in rete. Ogni byte arriva rtt/2 dopo in ogni verso,
quindi un viaggio andata e ritorno costa rtt in più. Con --banda il flusso in
ogni verso non supera quei megabit al secondo. L'ordine dei byte resta
quello. Usa solo la libreria standard di Python.

Uso:
  python3 -I scripts/latency-proxy.py --ascolta 127.0.0.1:15432 --verso 127.0.0.1:5432 --rtt 20
  python3 -I scripts/latency-proxy.py ... --rtt 80 --banda 10      # 80 ms e 10 Mbit/s
  python3 -I scripts/latency-proxy.py --prova                      # controlla da sé ritardo e dati

Poi la connessione di Deer Client punta a 127.0.0.1:15432. Su Linux, con i
permessi, si può anche usare tc netem.
"""
import argparse
import asyncio
import os
import sys
import time


def address(text):
    host, _, port = text.rpartition(":")
    return host or "127.0.0.1", int(port)


async def pipe(reader, writer, delay, bytes_per_second):
    """Copia da reader a writer: ogni pezzo parte `delay` secondi dopo, senza superare la banda."""
    loop = asyncio.get_running_loop()
    queue = asyncio.Queue()
    free_at = 0.0

    async def deliver():
        while True:
            due, chunk = await queue.get()
            if chunk is None:
                break
            wait = due - loop.time()
            if wait > 0:
                await asyncio.sleep(wait)
            writer.write(chunk)
            await writer.drain()
        if writer.can_write_eof():
            writer.write_eof()

    sender = asyncio.create_task(deliver())
    try:
        try:
            # Se l'invio è già finito la destinazione non c'è più: inutile leggere ancora.
            while not sender.done():
                chunk = await reader.read(65536)
                now = loop.time()
                if not chunk:
                    break
                if bytes_per_second:
                    # La banda: un pezzo esce quando il precedente è passato tutto.
                    start = max(now, free_at)
                    free_at = start + len(chunk) / bytes_per_second
                    due = free_at + delay
                else:
                    due = now + delay
                await queue.put((due, chunk))
        except OSError:
            pass
        await queue.put((0, None))
        try:
            await sender
        except OSError:
            pass
    finally:
        # Anche con la cancellazione, l'invio non resta mai in sospeso.
        sender.cancel()
        await asyncio.gather(sender, return_exceptions=True)


async def close(*writers):
    """Chiude le connessioni e aspetta che i trasporti siano chiusi davvero."""
    for w in writers:
        w.close()
    for w in writers:
        try:
            await w.wait_closed()
        except OSError:
            pass


async def handle(client_reader, client_writer, target, delay, bandwidth):
    writers = [client_writer]
    try:
        try:
            server_reader, server_writer = await asyncio.open_connection(*target)
        except OSError as e:
            print(f"proxy: {target[0]}:{target[1]} non risponde: {e}", file=sys.stderr)
            return
        writers.append(server_writer)
        pipes = [asyncio.create_task(pipe(client_reader, server_writer, delay, bandwidth)),
                 asyncio.create_task(pipe(server_reader, client_writer, delay, bandwidth))]
        try:
            await asyncio.gather(*pipes)
        finally:
            for p in pipes:
                p.cancel()
            await asyncio.gather(*pipes, return_exceptions=True)
    finally:
        await close(*writers)


async def listen_on(handler, address_pair, tasks):
    """Un server che tiene in `tasks` i gestori delle connessioni finché non finiscono.

    asyncio non li trattiene da sé: senza un riferimento possono sparire ancora in sospeso.
    """
    def accept(reader, writer):
        task = asyncio.create_task(handler(reader, writer))
        tasks.add(task)
        task.add_done_callback(tasks.discard)

    return await asyncio.start_server(accept, *address_pair)


async def serve(listen, target, rtt_ms, mbit, tasks):
    delay = rtt_ms / 2000.0
    bandwidth = mbit * 1_000_000 / 8 if mbit else 0
    server = await listen_on(lambda r, w: handle(r, w, target, delay, bandwidth), listen, tasks)
    print(f"proxy: {listen[0]}:{listen[1]} → {target[0]}:{target[1]}, rtt {rtt_ms} ms"
          + (f", {mbit} Mbit/s" if mbit else ""), flush=True)
    return server


async def self_test():
    """Un server eco dietro il proxy: ritardo misurato, banda e dati uguali."""
    async def echo(reader, writer):
        while data := await reader.read(65536):
            writer.write(data)
            await writer.drain()
        await close(writer)

    echoes = set()
    origin = await listen_on(echo, ("127.0.0.1", 0), echoes)
    origin_port = origin.sockets[0].getsockname()[1]
    failures = []
    for rtt, mbit, size in ((0, 0, 1), (40, 0, 1), (80, 0, 1), (20, 8, 1_000_000)):
        handlers = set()
        proxy = await serve(("127.0.0.1", 0), ("127.0.0.1", origin_port), rtt, mbit, handlers)
        port = proxy.sockets[0].getsockname()[1]
        reader, writer = await asyncio.open_connection("127.0.0.1", port)
        payload = os.urandom(size)
        start = time.perf_counter()
        writer.write(payload)
        await writer.drain()
        received = await reader.readexactly(size)
        elapsed = (time.perf_counter() - start) * 1000
        await close(writer)
        proxy.close()
        await asyncio.gather(*handlers)
        await proxy.wait_closed()
        # Con la banda l'andata e il ritorno dell'eco si sovrappongono: il carico passa una volta.
        minimum = rtt + (size * 8 / (mbit * 1000) if mbit else 0)
        ok = received == payload and elapsed >= minimum - 1 and elapsed < minimum + 150
        print(f"PROVA rtt={rtt} ms banda={mbit or '-'} Mbit/s byte={size} misurato={elapsed:.1f} ms "
              f"atteso≥{minimum:.1f} ms {'OK' if ok else 'FALLITA'}")
        if not ok:
            failures.append(rtt)
    origin.close()
    await asyncio.gather(*echoes)
    await origin.wait_closed()
    return not failures


def main():
    ap = argparse.ArgumentParser(description="Proxy TCP con latenza e banda limitata")
    ap.add_argument("--ascolta", default="127.0.0.1:15432", help="dove ascolta il proxy")
    ap.add_argument("--verso", help="il server vero, host:porta")
    ap.add_argument("--rtt", type=float, default=20, help="ritardo andata e ritorno aggiunto, in ms")
    ap.add_argument("--banda", type=float, default=0, help="banda per verso in Mbit/s (0 = senza limite)")
    ap.add_argument("--prova", action="store_true", help="controlla ritardo, banda e dati, poi esce")
    a = ap.parse_args()
    if a.prova:
        sys.exit(0 if asyncio.run(self_test()) else 1)
    if not a.verso:
        ap.error("serve --verso host:porta")

    async def run():
        handlers = set()
        server = await serve(address(a.ascolta), address(a.verso), a.rtt, a.banda, handlers)
        try:
            await asyncio.get_running_loop().create_future()  # fino all'interruzione
        finally:
            server.close()
            for task in handlers:
                task.cancel()
            await asyncio.gather(*handlers, return_exceptions=True)
            await server.wait_closed()

    try:
        asyncio.run(run())
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()

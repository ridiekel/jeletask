package io.github.ridiekel.jeletask.mockserver;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A free port for something a test takes offline while a client keeps trying to reach it.
 * <p>
 * Not one the operating system hands out, like port 0 gives: those are also the ports it uses for the outgoing side of
 * a connection. A client that keeps connecting to such a port while nobody listens there sooner or later gets that very
 * port for its own side, and is then connected to itself and reads back what it writes. On a machine with a small
 * range of those ports that takes a few seconds. A port is not handed out twice either, so whatever an earlier test
 * left behind cannot reach a later one.
 */
public final class FreePort {
    // Below the ranges the operating systems use for outgoing connections: Linux starts at 32768, macOS and Windows at 49152
    private static final int FIRST = 20000;
    private static final int COUNT = 10000;
    private static final AtomicInteger NEXT = new AtomicInteger(ThreadLocalRandom.current().nextInt(COUNT));

    private FreePort() {
    }

    public static int find() {
        for (int attempt = 0; attempt < COUNT; attempt++) {
            int port = FIRST + Math.floorMod(NEXT.getAndIncrement(), COUNT);
            try (ServerSocket probe = new ServerSocket()) {
                probe.setReuseAddress(true);
                probe.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
                return port;
            } catch (IOException _) {
                // In use by something else on this machine: the next one
            }
        }
        throw new IllegalStateException("No free port between " + FIRST + " and " + (FIRST + COUNT));
    }
}

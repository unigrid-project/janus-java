/*
    The Janus Wallet
    Copyright © 2021-2026 Stiftelsen The Unigrid Foundation

    This program is free software: you can redistribute it and/or modify it under the terms of the
    addended GNU Affero General Public License as published by the Free Software Foundation, version 3
    of the License (see COPYING and COPYING.addendum).

    This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without
    even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
    GNU Affero General Public License for more details.

    You should have received an addended copy of the GNU Affero General Public License with this program.
    If not, see <http://www.gnu.org/licenses/> and <https://github.com/unigrid-project/janus-java>.
 */

package org.unigrid.janus.core.hedgehog;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** Ports on the loopback address of this computer, for the processes a test starts there. */
public final class Loopback {
	private static final int STARTS = 5;

	private Loopback() {
	}

	/**
	 * A port nothing listened on a moment ago, for connections or for datagrams, which something else may still
	 * take before the test does.
	 */
	public static int free() {
		while (true) {
			try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
				if (isFreeForDatagrams(socket.getLocalPort())) {
					return socket.getLocalPort();
				}
			} catch (IOException e) {
				throw new UncheckedIOException("No port is free on the loopback address", e);
			}
		}
	}

	/* Hedgehog's peers talk over datagrams, whose ports are taken apart from those of connections. */
	static boolean isFreeForDatagrams(final int port) {
		try (DatagramSocket socket = new DatagramSocket(port, InetAddress.getLoopbackAddress())) {
			return true;
		} catch (SocketException e) {
			return false;
		}
	}

	/**
	 * What a start on as many different free ports as it asks for gives. A port taken between being picked and
	 * being listened on makes the process of the start die, which it reports as an IllegalStateException; such a
	 * start is tried again on other ports, five times in all, after which the last failure is thrown with the
	 * earlier ones it follows.
	 */
	public static <T> T withFreePorts(final int count, final Function<int[], T> start) {
		final List<IllegalStateException> failures = new ArrayList<>();

		while (failures.size() < STARTS) {
			try {
				return start.apply(different(count));
			} catch (IllegalStateException e) {
				failures.add(e);
			}
		}

		final IllegalStateException last = failures.removeLast();

		failures.forEach(last::addSuppressed);
		throw last;
	}

	private static int[] different(final int count) {
		final Set<Integer> ports = new LinkedHashSet<>();

		while (ports.size() < count) {
			ports.add(free());
		}

		return ports.stream().mapToInt(Integer::intValue).toArray();
	}
}

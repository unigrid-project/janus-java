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

import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import net.jqwik.api.Example;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class LoopbackTest {
	@Example
	public void shouldGiveAPortThatCanBeListenedOn() {
		assertDoesNotThrow(() -> new ServerSocket(Loopback.free(), 1, InetAddress.getLoopbackAddress()).close());
	}

	@Example
	public void shouldNotCountAPortAsFreeWhileADatagramSocketHoldsIt() throws SocketException {
		try (DatagramSocket held = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
			assertFalse(Loopback.isFreeForDatagrams(held.getLocalPort()));
		}
	}

	@Example
	public void shouldGiveAPortThatTakesDatagrams() {
		assertDoesNotThrow(() -> new DatagramSocket(Loopback.free(), InetAddress.getLoopbackAddress()).close());
	}

	@Example
	public void shouldGiveAsManyDifferentPortsAsAStartAsksFor() {
		final int[] ports = Loopback.withFreePorts(4, given -> given);

		assertEquals(4, ports.length);
		assertEquals(4, Arrays.stream(ports).distinct().count());
	}

	@Example
	public void shouldStartAgainAfterAStartWhosePortWasTaken() {
		final AtomicInteger starts = new AtomicInteger();
		final int[] ports = Loopback.withFreePorts(2, given -> {
			if (starts.incrementAndGet() == 1) {
				throw new IllegalStateException("Hedgehog stopped as it started");
			}

			return given;
		});

		assertEquals(2, starts.get());
		assertEquals(2, ports.length);
	}

	@Example
	public void shouldGiveUpWithTheLastFailureAfterFiveStartsThatFailed() {
		final AtomicInteger starts = new AtomicInteger();
		final IllegalStateException failure = assertThrows(IllegalStateException.class,
			() -> Loopback.withFreePorts(2, given -> {
				throw new IllegalStateException("start " + starts.incrementAndGet());
			})
		);

		assertEquals(5, starts.get());
		assertEquals("start 5", failure.getMessage());
		assertArrayEquals(new String[] {"start 1", "start 2", "start 3", "start 4"},
			Arrays.stream(failure.getSuppressed()).map(Throwable::getMessage).toArray()
		);
	}

	@Example
	public void shouldNotStartAgainAfterAFailureThatIsNoTakenPort() {
		final AtomicInteger starts = new AtomicInteger();

		assertThrows(IllegalArgumentException.class, () -> Loopback.withFreePorts(1, given -> {
			starts.incrementAndGet();
			throw new IllegalArgumentException("no such option");
		}));
		assertEquals(1, starts.get());
	}
}

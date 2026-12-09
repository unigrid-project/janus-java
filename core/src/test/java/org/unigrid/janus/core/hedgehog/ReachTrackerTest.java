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

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.BeforeTry;
import org.unigrid.janus.core.hedgehog.HedgehogClient.Peer;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ReachTrackerTest {
	private static final String SEED = "127.0.0.1:47111";
	private static final String OTHER_SEED = "127.0.0.1:47112";

	private AtomicLong clock;
	private ReachTracker tracker;

	@BeforeTry
	public void startTheClock() {
		clock = new AtomicLong(Long.MAX_VALUE - Duration.ofSeconds(30).toNanos());
		tracker = new ReachTracker(clock::get, Duration.ofSeconds(70));
	}

	private boolean reached(final Peer... peers) {
		return tracker.reached(Optional.of(Arrays.asList(peers)));
	}

	private void elapse(final int seconds) {
		clock.addAndGet(Duration.ofSeconds(seconds).toNanos());
	}

	@Example
	public void shouldSayNoWhenHedgehogDoesNotAnswer() {
		assertFalse(tracker.reached(Optional.empty()));
		assertFalse(tracker.reached(Optional.of(List.of())));
		assertFalse(reached((Peer) null));
	}

	@Example
	public void shouldTrustWhatHedgehogSaysOverAPing() {
		assertFalse(reached(new Peer(SEED, false, 1_250_000), new Peer(OTHER_SEED, false, 0)));
	}

	@Example
	public void shouldReachTheNetworkThroughOneConnectedPeer() {
		assertTrue(reached(new Peer(SEED, false, 0), new Peer(OTHER_SEED, true, 1_250_000)));
	}

	@Example
	public void shouldStillReachTheNetworkWhenAPeerBesideItIsNothing() {
		assertTrue(reached(null, new Peer(SEED, true, 1_250_000)));
	}

	@Example
	public void shouldReachTheNetworkOnceAPeerOfAnOlderHedgehogWasPinged() {
		assertTrue(reached(new Peer(SEED, null, 0), new Peer(OTHER_SEED, null, 1_250_000)));
	}

	@Example
	public void shouldNotReachTheNetworkWhileNoPeerOfAnOlderHedgehogWasPinged() {
		assertFalse(reached(new Peer(SEED, null, 0)));
	}

	/* The clock starts near where it wraps around, which only the difference between two readings survives. */
	@Example
	public void shouldCountANodeSeenForTheFirstTimeAsFreshForOneWindow() {
		assertTrue(reached(new Peer(SEED, null, 5)));
		elapse(69);
		assertTrue(reached(new Peer(SEED, null, 5)));
		elapse(2);
		assertFalse(reached(new Peer(SEED, null, 5)));
	}
}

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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;
import org.unigrid.janus.core.hedgehog.HedgehogClient.Peer;

/**
 * Whether Hedgehog reaches the network, judged from its peer list as it changes from one look to the next. A
 * newer Hedgehog says of each node whether it is connected, which is taken as it is. An older one only gives
 * the nanoseconds its last ping took and keeps that after the node has gone, so a ping only counts while it
 * moves: a node seen for the first time, or whose ping changed, counts as reached for one window from then.
 */
public final class ReachTracker {
	/** Long enough for Hedgehog to ping a node again, short enough to notice soon after it stops. */
	public static final Duration WINDOW = Duration.ofSeconds(70);

	private record Seen(long nsPing, long changed) {
	}

	private final LongSupplier nanoClock;
	private final long window;
	private final Map<String, Seen> seen = new HashMap<>();

	public ReachTracker() {
		this(System::nanoTime, WINDOW);
	}

	/** The clock gives nanoseconds that only ever grow, as {@link System#nanoTime()} does, never a wall time. */
	public ReachTracker(final LongSupplier nanoClock, final Duration window) {
		this.nanoClock = nanoClock;
		this.window = window.toNanos();
	}

	/**
	 * Whether the network is reached, given the peer list Hedgehog answered with, or empty when it did not
	 * answer. No answer, no nodes, or only nodes given as null, mean it is not, and every node is forgotten.
	 */
	public synchronized boolean reached(final Optional<List<Peer>> peers) {
		final long now = nanoClock.getAsLong();
		final List<Peer> listed = peers.orElse(List.of()).stream().filter(Objects::nonNull).toList();
		final Map<String, Seen> still = new HashMap<>();

		for (final Peer peer : listed) {
			final Seen before = seen.get(peer.address());

			still.put(peer.address(), before != null && before.nsPing() == peer.nsPing() ? before
				: new Seen(peer.nsPing(), now)
			);
		}

		seen.clear();
		seen.putAll(still);

		if (listed.stream().anyMatch(peer -> peer.connected() != null)) {
			return listed.stream().anyMatch(peer -> Boolean.TRUE.equals(peer.connected()));
		}

		return listed.stream().anyMatch(peer -> peer.nsPing() > 0 && fresh(seen.get(peer.address()), now));
	}

	/* Readings are only ever subtracted from each other, which stays right when the clock wraps around. */
	private boolean fresh(final Seen node, final long now) {
		return now - node.changed() < window;
	}
}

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

package org.unigrid.janus.ui.controller;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.unigrid.janus.core.wallet.WalletAddress;
import org.unigrid.janus.core.wallet.WalletFunds;
import org.unigrid.janus.ui.view.AddressKind;
import org.unigrid.janus.ui.view.AddressStanding;
import org.unigrid.janus.ui.view.AddressesBodyView;
import org.unigrid.janus.ui.view.AddressesView;
import org.unigrid.janus.ui.view.Amounts;
import org.unigrid.janus.ui.view.Pager;

/** The wallet's addresses as the lines of the Addresses tab, narrowed and handed out a page at a time. */
final class AddressLines {
	static final int SIZE = 25;

	/**
	 * What the tab is narrowed to and the page of it on show, changed as one so that a draw never sees half a
	 * change.
	 */
	record Listing(AddressKind kind, AddressStanding standing, String query, int page) {
		static final Listing EVERYTHING = new Listing(AddressKind.ALL, AddressStanding.ALL, "", 1);

		Listing withKind(AddressKind kind) {
			return new Listing(kind, standing, query, 1);
		}

		Listing withStanding(AddressStanding standing) {
			return new Listing(kind, standing, query, 1);
		}

		Listing withQuery(String query) {
			return new Listing(kind, standing, query, 1);
		}

		Listing withPage(int page) {
			return new Listing(kind, standing, query, page);
		}

		boolean narrowed() {
			return kind != AddressKind.ALL || standing != AddressStanding.ALL || !query.isEmpty();
		}
	}

	private AddressLines() {
	}

	static AddressesView of(WalletFunds funds, Listing listing) {
		return new AddressesView(listing.query(), listing.kind(), listing.standing(), standings(funds, listing),
			kinds(funds, listing),
			page(funds, listing), Amounts.count(funds.snapshot().tipHeight()), note(funds)
		);
	}

	static AddressesBodyView page(WalletFunds funds, Listing listing) {
		final List<WalletAddress> matching = matching(funds, listing);
		final Pager pager = Pager.of(matching.size(), listing.page(), SIZE);

		return new AddressesBodyView(lines(matching, pager), pager, listing.narrowed());
	}

	private static List<WalletAddress> matching(WalletFunds funds, Listing listing) {
		final String sought = listing.query().toLowerCase(Locale.ROOT);

		return funds.addresses().stream()
			.filter(address -> ofKind(address, listing))
			.filter(address -> listing.standing() == AddressStanding.ALL
				|| standingOf(address.standing()) == listing.standing())
			.filter(address -> sought.isEmpty() || address.address().toLowerCase(Locale.ROOT).contains(sought))
			.toList();
	}

	/* A page takes the place of the one before it, so each opens with the kind of its first line. */
	private static List<AddressesView.Line> lines(List<WalletAddress> matching, Pager pager) {
		final List<AddressesView.Line> lines = new ArrayList<>();

		for (int i = pager.from(); i < pager.to(); i++) {
			final WalletAddress address = matching.get(i);
			final boolean opens = i == pager.from() || address.kind() != matching.get(i - 1).kind();

			lines.add(line(address, opens));
		}

		return lines;
	}

	private static AddressesView.Line line(WalletAddress address, boolean opens) {
		final boolean evm = address.kind() == WalletAddress.Kind.EVM;

		return new AddressesView.Line(opens ? heading(address.kind()) : null, address.address(),
			evm ? "new" : "legacy", evm ? "New" : "Legacy",
			address.awaitingMint() ? "awaiting" : stateOf(address.standing()), caption(address),
			address.standing() == WalletAddress.Standing.FUNDED ? Amounts.plain(address.balance()) : null,
			!evm && address.transactionCount() > 0
		);
	}

	private static String heading(WalletAddress.Kind kind) {
		return switch (kind) {
			case EVM -> "New · from your recovery phrase";
			case LEGACY -> "Legacy · from the frozen chain";
		};
	}

	private static String stateOf(WalletAddress.Standing standing) {
		return switch (standing) {
			case FUNDED -> "funded";
			case HISTORY_ONLY -> "history";
			case NEVER_USED -> "unused";
		};
	}

	private static String caption(WalletAddress address) {
		final String standing = captionOf(address);

		if (address.transactionCount() == 0) {
			return standing;
		}

		return standing + " · " + (address.transactionCount() == 1 ? "1 transaction"
			: Amounts.count(address.transactionCount()) + " transactions");
	}

	private static String captionOf(WalletAddress address) {
		if (address.awaitingMint()) {
			return "Awaiting mint";
		}

		return switch (address.standing()) {
			case FUNDED -> "Holding funds";
			case HISTORY_ONLY -> "History only";
			case NEVER_USED -> "Never used";
		};
	}

	private static AddressKind kindOf(WalletAddress.Kind kind) {
		return kind == WalletAddress.Kind.EVM ? AddressKind.NEW : AddressKind.LEGACY;
	}

	private static AddressStanding standingOf(WalletAddress.Standing standing) {
		return switch (standing) {
			case FUNDED -> AddressStanding.FUNDED;
			case HISTORY_ONLY -> AddressStanding.HISTORY;
			case NEVER_USED -> AddressStanding.UNUSED;
		};
	}

	private static boolean ofKind(WalletAddress address, Listing listing) {
		return listing.kind() == AddressKind.ALL || kindOf(address.kind()) == listing.kind();
	}

	/* Each figure counts what pressing it would list, so it follows the kind chosen. */
	private static List<AddressesView.Tally> standings(WalletFunds funds, Listing listing) {
		final Map<AddressStanding, Integer> counts = new EnumMap<>(AddressStanding.class);

		funds.addresses().stream().filter(address -> ofKind(address, listing)).forEach(address -> {
			counts.merge(AddressStanding.ALL, 1, Integer::sum);
			counts.merge(standingOf(address.standing()), 1, Integer::sum);
		});

		return Arrays.stream(AddressStanding.values())
			.map(standing -> standingTally(standing, counts.getOrDefault(standing, 0), listing))
			.toList();
	}

	private static AddressesView.Tally standingTally(AddressStanding standing, int count, Listing listing) {
		return new AddressesView.Tally(standing.label(), Amounts.count(count), standing.vals(),
			listing.standing() == standing, standing.key(), count == 0
		);
	}

	private static List<AddressesView.Tally> kinds(WalletFunds funds, Listing listing) {
		final List<WalletAddress> addresses = funds.addresses();
		final int newer = (int) addresses.stream()
			.filter(address -> address.kind() == WalletAddress.Kind.EVM).count();

		if (newer == 0 || newer == addresses.size()) {
			return List.of();
		}

		return List.of(kindTally(AddressKind.ALL, addresses.size(), listing),
			kindTally(AddressKind.NEW, newer, listing),
			kindTally(AddressKind.LEGACY, addresses.size() - newer, listing)
		);
	}

	private static AddressesView.Tally kindTally(AddressKind kind, int count, Listing listing) {
		return new AddressesView.Tally(kind.label(), Amounts.count(count), kind.vals(), listing.kind() == kind,
			null, false
		);
	}

	private static String note(WalletFunds funds) {
		final boolean newer = funds.addresses().stream()
			.anyMatch(address -> address.kind() == WalletAddress.Kind.EVM);
		final boolean legacy = funds.addresses().stream()
			.anyMatch(address -> address.kind() == WalletAddress.Kind.LEGACY);

		if (newer && legacy) {
			return "New addresses show what the mint promises them; legacy ones their frozen balance.";
		}

		return newer ? "New addresses were never on the legacy chain; each shows what the mint promises it."
			: "This wallet has no new addresses; they come with a recovery phrase.";
	}
}

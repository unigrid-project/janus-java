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

package org.unigrid.janus.core.wallet;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.Collectors;
import net.jqwik.api.Example;
import org.unigrid.janus.core.hedgehog.AddressBalance;
import org.unigrid.janus.core.hedgehog.SignatureStatus;
import org.unigrid.janus.core.hedgehog.SnapshotInfo;
import org.unigrid.janus.core.wallet.WalletTransaction.Kind;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class WalletFundsTest {
	private static final SnapshotInfo SNAPSHOT = new SnapshotInfo("ab", 3172666, 1, 1, 1, BigDecimal.ONE,
		BigDecimal.ZERO, Instant.parse("2026-09-14T10:15:30Z"), SignatureStatus.SIGNED
	);

	private static WalletTransaction tx(final String txid, final String when, final String amount, final Kind kind) {
		return new WalletTransaction(txid, Instant.parse(when), 1, new BigDecimal(amount), kind,
			new TreeSet<>(List.of("Hone"))
		);
	}

	private static Optional<AddressBalance> balance(final String address, final String amount, final int count) {
		return Optional.of(new AddressBalance(address, new BigDecimal(amount), count));
	}

	private static void same(final String expected, final BigDecimal actual) {
		assertEquals(0, new BigDecimal(expected).compareTo(actual), () -> expected + " but was " + actual);
	}

	private static int count(Map<WalletAddress.Standing, Long> standing, WalletAddress.Standing which) {
		return standing.getOrDefault(which, 0L).intValue();
	}

	@Example
	public void shouldAddUpWhatCameInWentOutAndWasEarned() {
		final WalletFunds funds = WalletFunds.of(Map.of("Hone", balance("Hone", "72", 3)), List.of(
			tx("c", "2019-03-03T00:00:00Z", "12", Kind.STAKED),
			tx("b", "2019-03-02T00:00:00Z", "-40", Kind.SENT),
			tx("a", "2019-03-01T00:00:00Z", "100", Kind.RECEIVED)
		), SNAPSHOT, ZoneOffset.UTC);

		same("72", funds.total());
		same("72", funds.historyNet());
		same("0", funds.awaitingMint());
		same("100", funds.received());
		same("40", funds.sent());
		same("12", funds.rewards());
	}

	/* An address owed a mint has a balance but no history, so its money is in the total and nowhere else. */
	@Example
	public void shouldShowMoneyAwaitingMintAndCountItsAddressAsHoldingFunds() {
		final Map<String, Optional<AddressBalance>> balances = new LinkedHashMap<>();

		balances.put("Hone", balance("Hone", "10", 1));
		balances.put("Hmint", balance("Hmint", "25", 0));

		final WalletFunds funds = WalletFunds.of(balances,
			List.of(tx("a", "2019-03-01T00:00:00Z", "10", Kind.RECEIVED)), SNAPSHOT, ZoneOffset.UTC
		);

		same("35", funds.total());
		same("25", funds.awaitingMint());
		assertEquals(new AddressBreakdown(2, 0, 0), funds.breakdown());
		assertEquals(List.of("Hmint", "Hone"), funds.funded().stream().map(AddressBalance::address).toList());
	}

	@Example
	public void shouldSortAddressesIntoHoldingHistoryOnlyAndNeverUsed() {
		final Map<String, Optional<AddressBalance>> balances = new LinkedHashMap<>();

		balances.put("Hfunded", balance("Hfunded", "1", 2));
		balances.put("Hspent", balance("Hspent", "0", 4));
		balances.put("Hpool", Optional.empty());
		balances.put("Hzero", balance("Hzero", "0", 0));

		final WalletFunds funds = WalletFunds.of(balances, List.of(), SNAPSHOT, ZoneOffset.UTC);

		assertEquals(new AddressBreakdown(1, 1, 2), funds.breakdown());
		assertEquals(4, funds.breakdown().total());
		assertEquals(List.of("Hfunded"), funds.funded().stream().map(AddressBalance::address).toList());
		assertEquals(List.of(), funds.monthly());
	}

	@Example
	public void shouldListEveryAddressHedgehogKnowsFundedEmptyOrOwedAMintInTheOrderOfTheWallet() {
		final Map<String, Optional<AddressBalance>> balances = new LinkedHashMap<>();

		balances.put("Hspent", balance("Hspent", "0", 4));
		balances.put("Hpool", Optional.empty());
		balances.put("Hfunded", balance("Hfunded", "1", 2));
		balances.put("Hunknown", Optional.empty());
		balances.put("Hmint", balance("Hmint", "25", 0));

		final WalletFunds funds = WalletFunds.of(balances, List.of(), SNAPSHOT, ZoneOffset.UTC);

		assertEquals(List.of("Hspent", "Hfunded", "Hmint"),
			funds.snapshotAddresses().stream().map(AddressBalance::address).toList()
		);
	}

	/* What the mint storage spork promises an EVM address counts as funds, but no EVM address is in the snapshot. */
	@Example
	public void shouldListNoSnapshotAddressesForAWalletOnlyPromisedMints() {
		final WalletFunds funds = WalletFunds.promised(Map.of("0xabc", balance("0xabc", "25", 0)), SNAPSHOT,
			ZoneOffset.UTC
		);

		same("25", funds.total());
		same("25", funds.awaitingMint());
		assertEquals(List.of(), funds.snapshotAddresses());
	}

	/* The holder looks for money before looking for the past, so the fullest funded address comes first. */
	@Example
	public void shouldListLegacyAddressesByStandingFullestFirstAndKeepTheWalletOrderAmongEquals() {
		final Map<String, Optional<AddressBalance>> balances = new LinkedHashMap<>();

		balances.put("Hpool", Optional.empty());
		balances.put("Hspent", balance("Hspent", "0", 4));
		balances.put("Hsmall", balance("Hsmall", "5", 2));
		balances.put("Hzero", balance("Hzero", "0", 0));
		balances.put("HspentAgain", balance("HspentAgain", "0", 2));
		balances.put("Hfull", balance("Hfull", "50", 9));

		final WalletFunds funds = WalletFunds.of(balances, List.of(), SNAPSHOT, ZoneOffset.UTC);

		assertEquals(List.of("Hfull", "Hsmall", "Hspent", "HspentAgain", "Hpool", "Hzero"),
			funds.addresses().stream().map(WalletAddress::address).toList()
		);
		assertEquals(List.of(WalletAddress.Kind.LEGACY),
			funds.addresses().stream().map(WalletAddress::kind).distinct().toList()
		);
	}

	@Example
	public void shouldListPromisedAddressesInTheOrderOfTheRecoveryPhraseWithFundedOnesAwaitingMint() {
		final Map<String, Optional<AddressBalance>> balances = new LinkedHashMap<>();

		balances.put("0xsecond", balance("0xsecond", "25", 0));
		balances.put("0xempty", Optional.empty());
		balances.put("0xfirst", balance("0xfirst", "40", 0));

		final WalletFunds funds = WalletFunds.promised(balances, SNAPSHOT, ZoneOffset.UTC);

		assertEquals(List.of("0xsecond", "0xempty", "0xfirst"),
			funds.addresses().stream().map(WalletAddress::address).toList()
		);
		assertEquals(List.of(WalletAddress.Kind.EVM),
			funds.addresses().stream().map(WalletAddress::kind).distinct().toList()
		);
		assertEquals(List.of(true, false, true),
			funds.addresses().stream().map(WalletAddress::awaitingMint).toList()
		);
	}

	/* A mixed wallet owes its new mints and its legacy history, but Hedgehog answers only for the legacy addresses. */
	@Example
	public void shouldCountThePromisesOfAMixedWalletAndListItsNewAddressesFirst() {
		final Map<String, Optional<AddressBalance>> promised = new LinkedHashMap<>();
		final Map<String, Optional<AddressBalance>> legacy = new LinkedHashMap<>();

		promised.put("0xabc", balance("0xabc", "25", 0));
		promised.put("0xdef", Optional.empty());
		legacy.put("Hfunded", balance("Hfunded", "10", 2));
		legacy.put("Hspent", balance("Hspent", "0", 5));

		final WalletFunds funds = WalletFunds.of(promised, legacy,
			List.of(tx("a", "2019-03-01T00:00:00Z", "10", Kind.RECEIVED)), SNAPSHOT, ZoneOffset.UTC
		);

		same("35", funds.total());
		same("25", funds.awaitingMint());
		assertEquals(new AddressBreakdown(2, 1, 1), funds.breakdown());
		assertEquals(List.of("Hfunded", "Hspent"),
			funds.snapshotAddresses().stream().map(AddressBalance::address).toList()
		);
		assertEquals(List.of("0xabc", "0xdef", "Hfunded", "Hspent"),
			funds.addresses().stream().map(WalletAddress::address).toList()
		);
	}

	@Example
	public void shouldCountTheStandingOfTheListedAddressesAsTheBreakdownCountsThem() {
		final Map<String, Optional<AddressBalance>> promised = new LinkedHashMap<>();
		final Map<String, Optional<AddressBalance>> legacy = new LinkedHashMap<>();

		promised.put("0xmint", balance("0xmint", "25", 0));
		promised.put("0xempty", Optional.empty());
		legacy.put("Hspent", balance("Hspent", "0", 4));
		legacy.put("Hfunded", balance("Hfunded", "10", 2));
		legacy.put("Hzero", balance("Hzero", "0", 0));

		final WalletFunds funds = WalletFunds.of(promised, legacy, List.of(), SNAPSHOT, ZoneOffset.UTC);
		final Map<WalletAddress.Standing, Long> standing = funds.addresses().stream()
			.collect(Collectors.groupingBy(WalletAddress::standing, Collectors.counting()));

		assertEquals(5, funds.breakdown().total());
		assertEquals(new AddressBreakdown(
			count(standing, WalletAddress.Standing.FUNDED),
			count(standing, WalletAddress.Standing.HISTORY_ONLY),
			count(standing, WalletAddress.Standing.NEVER_USED)
		), funds.breakdown());
	}

	@Example
	public void shouldCarryTheBalanceThroughMonthsWithoutTransactions() {
		final WalletFunds funds = WalletFunds.of(Map.of("Hone", balance("Hone", "70", 2)), List.of(
			tx("b", "2019-04-20T00:00:00Z", "-30", Kind.SENT),
			tx("a", "2019-01-15T00:00:00Z", "100", Kind.RECEIVED)
		), SNAPSHOT, ZoneOffset.UTC);

		assertEquals(List.of(YearMonth.of(2019, 1), YearMonth.of(2019, 2), YearMonth.of(2019, 3),
			YearMonth.of(2019, 4)), funds.monthly().stream().map(MonthlyBalance::month).toList()
		);
		same("100", funds.monthly().get(2).balance());
		same("70", funds.monthly().get(3).balance());
	}
}

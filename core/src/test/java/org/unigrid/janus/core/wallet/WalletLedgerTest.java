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

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import org.unigrid.janus.core.evm.EvmWallet;
import org.unigrid.janus.core.evm.EvmWalletStore;
import org.unigrid.janus.core.evm.LegacyVault;
import org.unigrid.janus.core.evm.Mnemonic;
import org.unigrid.janus.core.evm.SeedVault;
import org.unigrid.janus.core.hedgehog.AddressBalance;
import org.unigrid.janus.core.hedgehog.AddressTransaction;
import org.unigrid.janus.core.hedgehog.EntryKind;
import org.unigrid.janus.core.hedgehog.HedgehogStand;
import org.unigrid.janus.core.legacy.LegacyKey;
import org.unigrid.janus.core.legacy.LegacyWallet;
import org.unigrid.janus.core.legacy.WalletDump;
import org.unigrid.janus.core.wallet.LedgerState.Phase;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class WalletLedgerTest {
	private static final Path WALLET = fixture("plain-wallet.dat");
	private static final String PHRASE = "abandon abandon abandon abandon abandon abandon abandon abandon "
		+ "abandon abandon abandon about";

	private HedgehogStand stand;
	private List<String> addresses;
	private WalletLedger ledger;
	private Path wallets;

	private static Path fixture(final String name) {
		try {
			return Path.of(WalletLedgerTest.class.getResource("/org/unigrid/janus/core/legacy/" + name).toURI());
		} catch (URISyntaxException e) {
			throw new IllegalStateException(e);
		}
	}

	private static AddressTransaction entry(final String txid, final int height, final String amount,
		final EntryKind kind) {

		return new AddressTransaction(txid, Instant.parse("2019-03-01T00:00:00Z").plusSeconds(height), height,
			new BigDecimal(amount), kind
		);
	}

	@BeforeTry
	public void open() throws IOException {
		stand = HedgehogStand.start().signed();
		addresses = Files.readAllLines(fixture("plain-wallet.addresses"));
		ledger = new WalletLedger(stand.client(), ZoneOffset.UTC);
		wallets = Files.createTempDirectory("wallets");
	}

	@AfterTry
	public void close() throws IOException {
		ledger.stop();
		stand.close();

		try (Stream<Path> files = Files.walk(wallets)) {
			for (final Path path : files.sorted(Comparator.reverseOrder()).toList()) {
				Files.delete(path);
			}
		}
	}

	private LedgerState settle() throws InterruptedException {
		final Instant deadline = Instant.now().plusSeconds(20);

		while (ledger.state().phase() == Phase.LOADING && Instant.now().isBefore(deadline)) {
			Thread.sleep(20);
		}

		return ledger.state();
	}

	private EvmWallet evmWallet() {
		return EvmWallet.create(Mnemonic.parse(PHRASE), "pw", new SeedVault(new SecureRandom(), 16));
	}

	private Path save(final EvmWallet wallet) {
		return new EvmWalletStore(wallets).save(wallet);
	}

	private long mintRequests() {
		return stand.requests().stream()
			.filter(request -> "/gridspork/mint-storage".equals(request.getPath())).count();
	}

	/*
	 * An unchanged refresh asks the spork once and is then done; a refresh is only taken up once the one before it
	 * is done, so the spork being asked again says the first has been carried through.
	 */
	private void refreshWithoutChange(final Path wallet) throws InterruptedException {
		final Instant deadline = Instant.now().plusSeconds(20);
		final long before = mintRequests();

		ledger.refresh(wallet);

		while (mintRequests() < before + 2 && Instant.now().isBefore(deadline)) {
			Thread.sleep(10);
			ledger.refresh(wallet);
		}
	}

	/* Asks again until the re-read it starts has landed, which replaces the old funds with new ones. */
	private WalletFunds awaitReplaced(final Path wallet, final WalletFunds before) throws InterruptedException {
		final Instant deadline = Instant.now().plusSeconds(20);

		ledger.refresh(wallet);

		while (ledger.state().funds() == before && Instant.now().isBefore(deadline)) {
			Thread.sleep(10);
			ledger.refresh(wallet);
		}

		return ledger.state().funds();
	}

	@Example
	public void shouldReadEveryAddressOfTheWalletAndNetItsHistory() {
		stand.address(addresses.get(0), "480", entry("aa", 5, "1020", EntryKind.RECEIVED),
			entry("bb", 9, "-540", EntryKind.SENT)
		).address(addresses.get(1), "60", entry("bb", 9, "60", EntryKind.RECEIVED));

		final WalletFunds funds = ledger.read(WALLET);

		assertEquals(0, new BigDecimal("540").compareTo(funds.total()));
		assertEquals(List.of("bb", "aa"), funds.transactions().stream().map(WalletTransaction::txid).toList());
		assertEquals(new AddressBreakdown(2, 0, addresses.size() - 2), funds.breakdown());
		assertEquals(3172666, funds.snapshot().tipHeight());
	}

	@Example
	public void shouldAskHedgehogAboutSeveralAddressesAtOnceButNeverMoreThanFour() {
		stand.address(addresses.get(0), "480", entry("aa", 5, "480", EntryKind.RECEIVED))
			.slowedBy(Duration.ofMillis(15));

		final WalletFunds funds = ledger.read(WALLET);

		assertEquals(0, new BigDecimal("480").compareTo(funds.total()));
		assertTrue(stand.mostAtOnce() > 1, "Hedgehog was asked one thing at a time");
		assertTrue(stand.mostAtOnce() <= 4, "Hedgehog was asked " + stand.mostAtOnce() + " things at once");
	}

	@Example
	public void shouldKeepTheAddressesInTheOrderOfTheWalletWhateverOrderTheAnswersCome() {
		stand.address(addresses.get(3), "1", entry("aa", 1, "1", EntryKind.RECEIVED))
			.address(addresses.get(40), "2", entry("bb", 2, "2", EntryKind.RECEIVED))
			.slowedBy(Duration.ofMillis(5));

		final WalletFunds funds = ledger.read(WALLET);

		assertEquals(new AddressBreakdown(2, 0, addresses.size() - 2), funds.breakdown());
		assertEquals(List.of("bb", "aa"), funds.transactions().stream().map(WalletTransaction::txid).toList());
	}

	/* An address the snapshot knows stays on the list after it was emptied; one it does not know never gets there. */
	@Example
	public void shouldListTheSnapshotAddressesFundedAndEmptyInTheOrderOfTheWallet() {
		final String emptied = addresses.get(40);
		final String funded = addresses.get(3);

		stand.address(emptied, "0", entry("aa", 1, "5", EntryKind.RECEIVED), entry("bb", 2, "-5", EntryKind.SENT))
			.address(funded, "60", entry("cc", 3, "60", EntryKind.RECEIVED)).slowedBy(Duration.ofMillis(5));

		final List<AddressBalance> first = ledger.read(WALLET).snapshotAddresses();
		final List<AddressBalance> second = ledger.read(WALLET).snapshotAddresses();

		assertEquals(inWalletOrder(LegacyWallet.addresses(WALLET), funded, emptied), addressesOf(first));
		assertEquals(0, new BigDecimal("60").compareTo(first.get(addressesOf(first).indexOf(funded)).balance()));
		assertEquals(0, BigDecimal.ZERO.compareTo(first.get(addressesOf(first).indexOf(emptied)).balance()));
		assertEquals(first, second);
	}

	/*
	 * An address that never appeared on the chain but is owed a pending mint is known to Hedgehog all the same:
	 * it answers with what is owed and no transactions, and the address goes on the list with that balance.
	 */
	@Example
	public void shouldListAnAddressThatIsOnlyOwedAPendingMint() {
		final String owed = addresses.get(7);

		stand.address(owed, "25");

		final List<AddressBalance> listed = ledger.read(WALLET).snapshotAddresses();

		assertEquals(List.of(owed), addressesOf(listed));
		assertEquals(0, new BigDecimal("25").compareTo(listed.getFirst().balance()));
		assertEquals(0, listed.getFirst().transactionCount());
	}

	private static List<String> addressesOf(final List<AddressBalance> balances) {
		return balances.stream().map(AddressBalance::address).toList();
	}

	private static List<String> inWalletOrder(final Collection<String> wallet, final String... these) {
		return wallet.stream().filter(List.of(these)::contains).toList();
	}

	@Example
	public void shouldSayHowFarTheReadHasGotWhileItIsUnderWay() throws InterruptedException {
		stand.slowedBy(Duration.ofMillis(10));
		ledger.load(WALLET);

		final List<Integer> seen = new ArrayList<>();
		final Instant deadline = Instant.now().plusSeconds(30);

		while (ledger.state().phase() == Phase.LOADING && Instant.now().isBefore(deadline)) {
			final Integer progress = ledger.state().progress();

			if (progress != null && (seen.isEmpty() || !progress.equals(seen.getLast()))) {
				seen.add(progress);
			}

			Thread.sleep(5);
		}

		assertEquals(Phase.LOADED, ledger.state().phase());
		assertNull(ledger.state().progress());
		assertTrue(seen.size() > 1, "The progress was seen " + seen.size() + " times: " + seen);
		assertEquals(seen.stream().sorted().toList(), seen, "The progress went backwards: " + seen);
		assertTrue(seen.stream().allMatch(percent -> percent >= 0 && percent <= 100), seen.toString());
	}

	@Example
	public void shouldFailTheWholeReadWhenHedgehogFailsOnOneOfTheAddresses() throws InterruptedException {
		stand.address(addresses.get(5), "1", entry("aa", 1, "1", EntryKind.RECEIVED)).broken(addresses.get(5));
		ledger.load(WALLET);

		assertEquals(Phase.FAILED, settle().phase());
		assertEquals("Hedgehog stopped answering", ledger.state().reason());
	}

	@Example
	public void shouldPageThroughALongHistory() {
		final AddressTransaction[] many = new AddressTransaction[2345];

		for (int i = 0; i < many.length; i++) {
			many[i] = entry("t" + i, i, "1", EntryKind.MINED);
		}

		stand.address(addresses.get(0), "2345", many);
		assertEquals(2345, ledger.read(WALLET).transactions().size());
	}

	/* A history that fills its last page exactly is only known to end by the empty page after it. */
	@Example
	public void shouldReadAHistoryThatFillsExactlyOnePage() {
		final AddressTransaction[] page = new AddressTransaction[1000];

		for (int i = 0; i < page.length; i++) {
			page[i] = entry("t" + i, i, "1", EntryKind.MINED);
		}

		stand.address(addresses.get(0), "1000", page);

		final WalletFunds funds = ledger.read(WALLET);

		assertEquals(1000, funds.transactions().size());
		assertEquals(0, new BigDecimal("1000").compareTo(funds.historyNet()));
	}

	/* An address owed only a mint has a balance but nothing to page through. */
	@Example
	public void shouldNotAskForTheHistoryOfAnAddressWithoutAny() {
		stand.address(addresses.get(0), "25");
		ledger.read(WALLET);

		assertTrue(stand.requests().stream().map(URI::getPath).noneMatch(path -> path.endsWith("/transactions")),
			stand.requests()::toString
		);
	}

	@Example
	public void shouldFailWhenHedgehogStopsAnsweringMidwayThroughAHistory() throws InterruptedException {
		final AddressTransaction[] many = new AddressTransaction[1500];

		for (int i = 0; i < many.length; i++) {
			many[i] = entry("t" + i, i, "1", EntryKind.MINED);
		}

		stand.address(addresses.get(0), "1500", many).broken(addresses.get(0), 1000);
		ledger.load(WALLET);

		final LedgerState failed = settle();

		assertEquals(Phase.FAILED, failed.phase());
		assertEquals("Hedgehog stopped answering", failed.reason());
		assertNull(failed.funds());
	}

	@Example
	public void shouldLoadInTheBackgroundAndKeepWhatItLoaded() throws InterruptedException {
		stand.address(addresses.get(0), "1", entry("aa", 1, "1", EntryKind.RECEIVED));
		ledger.load(WALLET);

		final LedgerState loaded = settle();

		assertEquals(Phase.LOADED, loaded.phase());
		assertEquals(1, loaded.funds().transactions().size());
		assertEquals(Phase.LOADED, ledger.load(WALLET).phase());
	}

	@Example
	public void shouldFailWhenHedgehogStopsAnsweringAndStartOverOnRetry() throws InterruptedException {
		stand.address(addresses.get(0), "1", entry("aa", 1, "1", EntryKind.RECEIVED)).broken(addresses.get(0));
		ledger.load(WALLET);

		final LedgerState failed = settle();

		assertEquals(Phase.FAILED, failed.phase());
		assertEquals("Hedgehog stopped answering", failed.reason());
		assertEquals(null, failed.funds());

		stand.address(addresses.get(0), "1", entry("aa", 1, "1", EntryKind.RECEIVED));
		ledger.reset();
		ledger.load(WALLET);
		assertEquals(Phase.LOADED, settle().phase());
	}

	@Example
	public void shouldReadTheNextWalletWhenResetWhileTheLastOneIsStillBeingRead() throws InterruptedException,
		IOException {

		final Path next = fixture("encrypted-wallet.dat");

		stand.address(Files.readAllLines(fixture("encrypted-wallet.addresses")).get(0), "9",
			entry("aa", 1, "9", EntryKind.RECEIVED)
		).slowedBy(Duration.ofMillis(10));

		assertEquals(Phase.LOADING, ledger.load(WALLET).phase());
		ledger.reset();
		ledger.load(next);

		final LedgerState loaded = settle();

		assertEquals(Phase.LOADED, loaded.phase());
		assertEquals(0, new BigDecimal("9").compareTo(loaded.funds().total()));
	}

	@Example
	public void shouldOweAnEvmWalletWhatTheSporkPromisesIt() throws InterruptedException, IOException {
		final Path folder = Files.createTempDirectory("wallets");
		final EvmWallet wallet = EvmWallet.create(Mnemonic.parse("abandon abandon abandon abandon abandon abandon "
			+ "abandon abandon abandon abandon abandon about"), "pw", new SeedVault(new SecureRandom(), 16)
		);
		final List<String> evm = wallet.addresses();

		stand.mint(evm.get(0).toLowerCase(Locale.ROOT), 3200000, "1000").mint(evm.get(0), 3300000, "500")
			.mint(evm.get(2), 3200000, "25").mint(addresses.get(0), 3200000, "7");

		try {
			ledger.load(new EvmWalletStore(folder).save(wallet));

			final WalletFunds funds = settle().funds();

			assertEquals(0, new BigDecimal("1525").compareTo(funds.total()));
			assertEquals(0, new BigDecimal("1525").compareTo(funds.awaitingMint()));
			assertEquals(List.of(), funds.transactions());
			assertEquals(new AddressBreakdown(2, 0, EvmWallet.ADDRESSES - 2), funds.breakdown());
			assertEquals(List.of(), funds.snapshotAddresses());
			assertEquals(evm, funds.addresses().stream().map(WalletAddress::address).toList());
			assertEquals(List.of(WalletAddress.Kind.EVM),
				funds.addresses().stream().map(WalletAddress::kind).distinct().toList()
			);
			assertEquals(List.of(evm.get(0), evm.get(2)),
				funds.addresses().stream().filter(WalletAddress::awaitingMint)
					.map(WalletAddress::address).toList()
			);
		} finally {
			try (Stream<Path> files = Files.walk(folder)) {
				for (final Path path : files.sorted(Comparator.reverseOrder()).toList()) {
					Files.delete(path);
				}
			}
		}
	}

	@Example
	public void shouldAddThePromisedMintsToTheLegacyAddressesOfAnEvmWallet() throws InterruptedException,
		IOException {

		final Path folder = Files.createTempDirectory("wallets");
		final List<String> dumped = Files.readAllLines(fixture("wallet.dump.addresses"));
		final List<LegacyKey> keys = WalletDump.keys(fixture("wallet.dump"));
		final EvmWallet wallet = EvmWallet.create(Mnemonic.parse("abandon abandon abandon abandon abandon abandon "
			+ "abandon abandon abandon abandon abandon about"), "pw", new SeedVault(new SecureRandom(), 16),
			new LegacyVault(), keys
		);

		stand.address(dumped.get(0), "30", entry("aa", 1, "30", EntryKind.RECEIVED))
			.address(dumped.get(5), "12", entry("bb", 2, "12", EntryKind.RECEIVED))
			.mint(wallet.addresses().get(0), 3200000, "1000");

		try {
			ledger.load(new EvmWalletStore(folder).save(wallet));

			final WalletFunds funds = settle().funds();
			final List<String> funded = inWalletOrder(wallet.legacy().addresses(), dumped.get(0), dumped.get(5));
			final List<String> legacyOrder = Stream.concat(funded.stream(),
				wallet.legacy().addresses().stream().filter(address -> !funded.contains(address))
			).toList();
			final List<WalletAddress> listed = funds.addresses();

			assertEquals(0, new BigDecimal("1042").compareTo(funds.total()));
			assertEquals(new AddressBreakdown(3, 0, EvmWallet.ADDRESSES + dumped.size() - 3), funds.breakdown());
			assertEquals(2, funds.transactions().size());
			assertEquals(funded, addressesOf(funds.snapshotAddresses()));
			assertEquals(wallet.addresses(), listed.stream().limit(EvmWallet.ADDRESSES)
				.map(WalletAddress::address).toList()
			);
			assertEquals(List.of(WalletAddress.Kind.EVM), listed.stream().limit(EvmWallet.ADDRESSES)
				.map(WalletAddress::kind).distinct().toList()
			);
			assertEquals(legacyOrder, listed.stream().skip(EvmWallet.ADDRESSES)
				.map(WalletAddress::address).toList()
			);
			assertTrue(stand.requests().stream().map(URI::toString).noneMatch(request -> request.contains("0x")),
				stand.requests()::toString
			);
		} finally {
			try (Stream<Path> files = Files.walk(folder)) {
				for (final Path path : files.sorted(Comparator.reverseOrder()).toList()) {
					Files.delete(path);
				}
			}
		}
	}

	/* Each read stands in for the one before it, so the new promises replace the old and are not added to them. */
	@Example
	public void shouldTakeTheNewPromisesAsAWholeWhenTheSporkChanges() throws InterruptedException {
		final EvmWallet wallet = evmWallet();
		final List<String> evm = wallet.addresses();
		final Path saved = save(wallet);

		stand.mint(evm.get(0), 3200000, "1000").mint(evm.get(2), 3200000, "25");

		ledger.load(saved);
		final WalletFunds before = settle().funds();

		assertEquals(0, new BigDecimal("1025").compareTo(before.total()));

		stand.mint(evm.get(1), 3200000, "7").mintReplacing(evm.get(2), 3200000, "40");

		final WalletFunds after = awaitReplaced(saved, before);

		assertEquals(0, new BigDecimal("1047").compareTo(after.total()));
		assertEquals(0, new BigDecimal("1047").compareTo(after.awaitingMint()));
	}

	@Example
	public void shouldKeepTheSameFundsWhenTheMintsHaveNotChanged() throws InterruptedException {
		final EvmWallet wallet = evmWallet();
		final Path saved = save(wallet);

		stand.mint(wallet.addresses().get(0), 3200000, "1000");

		ledger.load(saved);
		final WalletFunds funds = settle().funds();

		refreshWithoutChange(saved);

		assertSame(funds, ledger.state().funds());
	}

	@Example
	public void shouldNotReadTheWalletAgainForAMintToAnAddressItDoesNotHold() throws InterruptedException {
		final EvmWallet wallet = evmWallet();
		final Path saved = save(wallet);

		stand.mint(wallet.addresses().get(0), 3200000, "1000");

		ledger.load(saved);
		final WalletFunds funds = settle().funds();

		stand.mint("0xa5ddress0fAnother", 3200000, "500");

		refreshWithoutChange(saved);

		assertSame(funds, ledger.state().funds());
	}

	@Example
	public void shouldKeepTheFundsWhenTheMintSporkStopsAnswering() throws InterruptedException {
		final EvmWallet wallet = evmWallet();
		final Path saved = save(wallet);

		stand.mint(wallet.addresses().get(0), 3200000, "1000");

		ledger.load(saved);
		final WalletFunds funds = settle().funds();

		stand.brokenMints();
		refreshWithoutChange(saved);

		assertEquals(Phase.LOADED, ledger.state().phase());
		assertSame(funds, ledger.state().funds());
	}

	/* The legacy balance already holds a mint the spork also names, so the spork must not add it a second time. */
	@Example
	public void shouldCountAMintTheLegacyBalanceHoldsOnlyOnce() throws InterruptedException {
		final String funded = addresses.get(0);

		stand.address(funded, "480", entry("aa", 5, "480", EntryKind.RECEIVED));

		ledger.load(WALLET);
		final WalletFunds before = settle().funds();

		assertEquals(0, new BigDecimal("480").compareTo(before.total()));

		stand.address(funded, "1000", entry("aa", 5, "480", EntryKind.RECEIVED),
			entry("bb", 6, "520", EntryKind.RECEIVED)
		).mint(funded, 3200000, "520");

		final WalletFunds after = awaitReplaced(WALLET, before);

		assertEquals(0, new BigDecimal("1000").compareTo(after.total()));
	}

	/* The same holds in a wallet of both kinds: the legacy balance carries the mint, the spork only signals it. */
	@Example
	public void shouldCountALegacyMintTheBalanceHoldsOnlyOnceInAMixedWallet() throws InterruptedException,
		IOException {

		final List<String> dumped = Files.readAllLines(fixture("wallet.dump.addresses"));
		final List<LegacyKey> keys = WalletDump.keys(fixture("wallet.dump"));
		final EvmWallet wallet = EvmWallet.create(
			Mnemonic.parse(PHRASE), "pw", new SeedVault(new SecureRandom(), 16), new LegacyVault(), keys
		);
		final String legacy = dumped.get(0);

		stand.address(legacy, "30", entry("aa", 1, "30", EntryKind.RECEIVED));

		final Path saved = save(wallet);

		ledger.load(saved);
		final WalletFunds before = settle().funds();

		assertEquals(0, new BigDecimal("30").compareTo(before.total()));

		stand.mint(legacy, 3200000, "30").mint(wallet.addresses().get(0), 3200000, "1000");

		final WalletFunds after = awaitReplaced(saved, before);

		assertEquals(0, new BigDecimal("1030").compareTo(after.total()));
	}

	/* A mint taken back is one of nothing, and an address owed nothing has never been used. */
	@Example
	public void shouldForgetAMintThatWasTakenBack() throws InterruptedException {
		final EvmWallet wallet = evmWallet();
		final String evm = wallet.addresses().get(0);
		final Path saved = save(wallet);

		stand.mint(evm, 3200000, "500");

		ledger.load(saved);
		final WalletFunds before = settle().funds();

		assertEquals(0, new BigDecimal("500").compareTo(before.total()));
		assertEquals(WalletAddress.Standing.FUNDED, before.addresses().get(0).standing());

		stand.mintReplacing(evm, 3200000, "0");

		final WalletFunds after = awaitReplaced(saved, before);

		assertEquals(0, BigDecimal.ZERO.compareTo(after.total()));
		assertEquals(WalletAddress.Standing.NEVER_USED, after.addresses().get(0).standing());
		assertFalse(after.addresses().get(0).awaitingMint());
	}

	@Example
	public void shouldSayWhenAnEvmWalletCannotBeRead() throws InterruptedException, IOException {
		final Path junk = Files.writeString(Files.createTempFile("evm-junk", ".json"), "not a wallet");

		try {
			ledger.load(junk);
			assertTrue(settle().unreadable());
		} finally {
			Files.delete(junk);
		}
	}

	@Example
	public void shouldSayWhenTheWalletCannotBeRead() throws InterruptedException, IOException {
		final Path junk = Files.writeString(Files.createTempFile("junk", ".dat"), "not a wallet");

		try {
			ledger.load(junk);

			final LedgerState failed = settle();

			assertEquals(Phase.FAILED, failed.phase());
			assertTrue(failed.unreadable());
		} finally {
			Files.delete(junk);
		}
	}
}

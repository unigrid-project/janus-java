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
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import org.unigrid.janus.core.evm.EvmWallet;
import org.unigrid.janus.core.evm.EvmWalletStore;
import org.unigrid.janus.core.evm.Mnemonic;
import org.unigrid.janus.core.evm.SeedVault;
import org.unigrid.janus.core.hedgehog.Board.Grant;
import org.unigrid.janus.core.hedgehog.HedgehogClient.Peer;
import org.unigrid.janus.core.hedgehog.HedgehogState.Phase;
import org.unigrid.janus.core.wallet.LedgerState;
import org.unigrid.janus.core.wallet.WalletAddress;
import org.unigrid.janus.core.wallet.WalletFunds;
import org.unigrid.janus.core.wallet.WalletLedger;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Two seeds and two wallets of the real Hedgehog on the loopback address of this computer, the wallets started by
 * Janus with settings of their own that name both seeds. The network is built once, since each Hedgehog takes its
 * time to start and to connect. Its board mints to an EVM wallet and a legacy one, which every node holds and Janus
 * reads; then it is taken apart seed by seed: the wallets stay on it while one seed is left, lose it once both are
 * gone and find it again when a seed comes back. Whatever goes wrong is told along with the nodes and mints each
 * Hedgehog lists and the end of its log, so that a failure can be understood without running it again.
 */
public class NetworkIT {
	private static final String FIRST_ADDRESS = "HQPjfHhSHs2rt97BrdGjT1BdL3Yg43yhXe";
	private static final String PHRASE = "abandon abandon abandon abandon abandon abandon abandon abandon abandon "
		+ "abandon abandon about";
	private static final String LOOPBACK = "127.0.0.1";
	private static final Duration POLL = Duration.ofSeconds(5);
	private static final Duration QUICK_POLL = Duration.ofMillis(200);
	private static final int LOG_TAIL = 20;
	private static final int SCRYPT_COST = 16;

	/* The chain of the mocked ledger never moves past its tip, so a legacy mint above it is due and one at it never. */
	private static final int TIP = MockBootstrap.tip(MockBootstrap.HISTORY);
	private static final String HISTORY_BALANCE = "480";
	private static final String MINTED_BALANCE = "505";

	/* An address of neither wallet, minted to so that a spork signed again can be told from the one before it. */
	private static final String OUTSIDER = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266";

	/* A co-signed spork was on every node at the first look on Linux, and Janus read a wallet in under a second. */
	private static final Duration MINTS_SPREAD = Duration.ofSeconds(30);
	private static final Duration JANUS_READS = Duration.ofSeconds(20);

	/*
	 * About twice what each took on Linux: the seeds answered each other's pings 35 seconds after they joined, the
	 * wallets were on the network and listed by the seeds 30 to 35 after they were ready, lost the network 65 to 71
	 * after the second seed went and found it again 25 after the first came back. The wallets were ready 10 seconds
	 * after they started, but a start depends on the computer more than the rest does, so they have as long as a
	 * seed has to answer.
	 */
	private static final Duration WALLET_START = Duration.ofSeconds(60);
	private static final Duration WALLETS_READY = WALLET_START;
	private static final Duration SEEDS_CONNECT = Duration.ofSeconds(70);
	private static final Duration WALLETS_REACH = Duration.ofSeconds(70);
	private static final Duration WALLETS_LISTED = Duration.ofSeconds(70);
	private static final Duration NETWORK_LOST = Duration.ofSeconds(140);
	private static final Duration NETWORK_FOUND = Duration.ofSeconds(60);

	/* Longer than a ping that stopped moving counts, so that it is the seed left that keeps the wallets on. */
	private static final Duration ONE_SEED_LEFT = ReachTracker.WINDOW.plusSeconds(30);

	/* A wallet as Janus runs it, the port the other nodes know it by, and whether Janus finds it on the network. */
	private record Wallet(String name, HedgehogService service, int netPort, Path log, ReachTracker tracker) {
		String address() {
			return LOOPBACK + ":" + netPort;
		}

		boolean reached() {
			return tracker.reached(service.client().peers());
		}
	}

	/* A moment the test counts from, named as its reports and failures name it. */
	private record Since(Instant at, String what) {
		static Since now(final String what) {
			return new Since(Instant.now(), what);
		}

		Duration took() {
			return Duration.between(at, Instant.now());
		}
	}

	private final List<Wallet> wallets = new ArrayList<>();
	private Path executable;
	private Path folder;
	private Board board;
	private Path ledger;
	private String networkKeys;
	private Path evmWallet;
	private String evmAddress;
	private Path legacyWallet;
	private SeedHedgehog first;
	private SeedHedgehog second;

	/* The legacy wallet holds the address the ledger has a history for; the EVM wallet is read without its password. */
	@BeforeTry
	public void makeALedgerAndTwoWallets() throws IOException, GeneralSecurityException {
		executable = PinnedHedgehog.executable();
		folder = Files.createTempDirectory("network");
		board = Board.of(executable, folder.resolve("board"));
		ledger = folder.resolve("bootstrap.dat");
		networkKeys = board.networkKeys();
		MockBootstrap.write(ledger, FIRST_ADDRESS, MockBootstrap.HISTORY, board.ledgerKeys());

		final EvmWallet evm = EvmWallet.create(Mnemonic.parse(PHRASE), "pw", new SeedVault(new SecureRandom(),
			SCRYPT_COST
		));

		evmWallet = new EvmWalletStore(folder.resolve("wallets")).save(evm);
		evmAddress = evm.addresses().getFirst();
		legacyWallet = folder.resolve("wallet.dat");

		try (InputStream in = NetworkIT.class.getResourceAsStream("/org/unigrid/janus/core/legacy/wallet.dat")) {
			Files.copy(in, legacyWallet);
		}
	}

	/* Every Hedgehog is ended whatever happened, and their homes go with the folder that holds them. */
	@AfterTry
	public void takeTheNetworkDown() throws IOException {
		try (SeedHedgehog _ = first; SeedHedgehog _ = second) {
			wallets.forEach(wallet -> wallet.service().stop());
		}

		try (Stream<Path> paths = Files.walk(folder)) {
			paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
		}
	}

	@Example
	public void shouldKeepTheWalletsOnTheNetworkWhileASeedIsThere() throws InterruptedException, IOException {
		final Since joined = startTheSeeds();
		final Since ready = startTheWallets();

		connectTheSeedsToEachOther(joined);
		connectTheWalletsToTheSeeds(ready);
		listTheWalletsOnTheSeeds(ready);
		mintOnceASecondBoardKeyHasSigned();
		countAMintSignedAgainOnce();
		showTheMintsInJanus();
		keepTheWalletsConnectedWhileOneSeedIsGone();
		loseTheNetworkWhenBothSeedsAreGone();
		reachAgainWhenASeedComesBack();
	}

	private Since startTheSeeds() {
		first = seed("first-seed");
		second = seed("second-seed");
		first.join(second);
		second.join(first);
		return Since.now("the seeds joined");
	}

	private SeedHedgehog seed(final String name) {
		return Loopback.withFreePorts(2, ports -> SeedHedgehog.start(executable, folder.resolve(name), ledger,
			ports[0], ports[1], networkKeys
		));
	}

	/*
	 * The wallets start while the seeds connect, since the start of each is as slow as that of a seed. What they
	 * do on the network is counted from when they are ready, as how long a start takes depends on the computer.
	 */
	private Since startTheWallets() throws InterruptedException, IOException {
		final int[] ports = Loopback.withFreePorts(4, given -> given);

		wallets.add(wallet("first-wallet", ports[0], ports[1]));
		wallets.add(wallet("second-wallet", ports[2], ports[3]));
		wallets.forEach(wallet -> wallet.service().prepare());

		final Since started = Since.now("the wallets started");

		await(started, WALLETS_READY, this::walletsReady, "The wallets were ready", "The wallets did not get ready");
		return Since.now("the wallets were ready");
	}

	/* The settings are those a user gives Janus, and the ledger is there already so that none is downloaded. */
	private Wallet wallet(final String name, final int restPort, final int netPort) throws IOException {
		final Path home = Files.createDirectories(folder.resolve(name));
		final Properties settings = new Properties();

		Files.copy(ledger, Files.createDirectories(SeedHedgehog.dataFolder(home)).resolve("bootstrap.dat"));
		settings.setProperty("os.name", System.getProperty("os.name"));
		settings.setProperty("user.home", home.toString());
		settings.setProperty(HedgehogLaunch.REST_PORT, Integer.toString(restPort));
		settings.setProperty(HedgehogLaunch.NETWORK_KEYS, networkKeys);
		settings.setProperty(HedgehogLaunch.ARGUMENTS, "--nethost=" + LOOPBACK + ",--netport=" + netPort
			+ ",--no-seeds"
		);
		settings.setProperty(HedgehogLaunch.HOME, home.toString());
		settings.setProperty(HedgehogLaunch.NODES, first.address() + "," + second.address());
		settings.setProperty(HedgehogLaunch.LOG, home.resolve("hedgehog.log").toString());
		settings.setProperty(HedgehogLaunch.START_TIMEOUT, Long.toString(WALLET_START.toSeconds()));

		final HedgehogLaunch launch = HedgehogLaunch.fromProperties(settings);
		final HedgehogLocation location = new HedgehogLocation(executable.toString(), null, "",
			System.getProperty("os.name"), Releases.unpinned(home)
		);
		final HedgehogInstaller installer = new HedgehogInstaller(Releases.unpinned(home));

		return new Wallet(name, new HedgehogService(location, installer, launch), netPort, launch.logFile(),
			new ReachTracker()
		);
	}

	private void connectTheSeedsToEachOther(final Since joined) throws InterruptedException {
		await(joined, SEEDS_CONNECT, () -> pinged(first, second) && pinged(second, first),
			"The seeds answered each other's pings", "The seeds did not answer each other's pings"
		);
	}

	private void connectTheWalletsToTheSeeds(final Since ready) throws InterruptedException {
		await(ready, WALLETS_REACH, () -> reach().stream().allMatch(Boolean::booleanValue),
			"The wallets reached the network", "The wallets did not reach the network"
		);
	}

	private void listTheWalletsOnTheSeeds(final Since ready) throws InterruptedException {
		await(ready, WALLETS_LISTED, () -> Stream.of(first, second).allMatch(seed -> wallets.stream()
			.allMatch(wallet -> listed(seed, wallet.address()).isPresent())),
			"The seeds listed both wallets", "The seeds did not list both wallets"
		);
	}

	/*
	 * The board mints to the EVM wallet at once, and to the legacy one above the tip and at it. Nothing counts on the
	 * first key alone, which cannot co-sign for itself either; once a second key has, every node holds all three
	 * mints and pays the legacy address the one above the tip only.
	 */
	private void mintOnceASecondBoardKeyHasSigned() throws InterruptedException {
		final Since asked = Since.now("the first board key was asked to propose");
		final String digest = board.propose(first, Grant.evm(evmAddress, Instant.EPOCH, 40),
			Grant.legacy(FIRST_ADDRESS, TIP + 1, 25), Grant.legacy(FIRST_ADDRESS, TIP, 7)
		);

		report("The first board key proposed three mints", asked);

		final Since cosigning = Since.now("the first board key was asked to co-sign its own proposal");
		final String refused = assertThrows(IllegalStateException.class,
			() -> board.cosignOwnProposal(first, digest)).getMessage();

		report("The first board key was refused", cosigning);
		expect(refused.contains("second, different network key"), "The first board key co-signed what it proposed, "
			+ "or was refused for another reason:\n" + refused
		);
		expect(nodes().allMatch(node -> held(node).isEmpty() && HISTORY_BALANCE.equals(balance(node))),
			"Mints counted on the first board key alone"
		);

		final Since asking = Since.now("the second board key was asked to co-sign");

		board.cosign(second, digest);
		report("The second board key co-signed", asking);
		await(Since.now("the second board key co-signed"), MINTS_SPREAD, QUICK_POLL, () -> holding(minted()),
			"Every node held the mints", "Not every node held the mints"
		);
	}

	/* A mint signed again for the same address and number stands in for the one before rather than adding to it. */
	private void countAMintSignedAgainOnce() throws InterruptedException {
		final Since asked = Since.now("the board was asked to sign the mints again");
		final Set<String> again = Stream.concat(minted().stream(), Stream.of(mint(OUTSIDER, 0, "1")))
			.collect(Collectors.toSet());

		board.mint(first, second, Grant.evm(evmAddress, Instant.EPOCH, 40), Grant.legacy(FIRST_ADDRESS, TIP + 1, 25),
			Grant.evm(OUTSIDER, Instant.EPOCH, 1)
		);
		report("The board signed the mints again", asked);
		await(Since.now("the board signed the mints again"), MINTS_SPREAD, QUICK_POLL, () -> holding(again),
			"Every node held the mints signed again once", "Not every node held the mints signed again once"
		);
	}

	private Set<String> minted() {
		return Set.of(mint(evmAddress, 0, "40"), mint(FIRST_ADDRESS, TIP + 1, "25"), mint(FIRST_ADDRESS, TIP, "7"));
	}

	/* What Janus makes of the mints at either wallet: the EVM wallet is owed them all, the legacy one on its history. */
	private void showTheMintsInJanus() throws InterruptedException {
		for (final Wallet wallet : wallets) {
			final WalletFunds evm = funds(wallet, evmWallet);
			final WalletAddress minted = evm.addresses().getFirst();
			final WalletFunds legacy = funds(wallet, legacyWallet);

			assertEquals(List.of("40", "40"), List.of(plain(evm.total()), plain(evm.awaitingMint())),
				wallet.name() + " should show the EVM wallet's total and what awaits its mint"
			);
			assertEquals(evmAddress + " EVM FUNDED 40", minted.address() + " " + minted.kind() + " "
				+ minted.standing() + " " + plain(minted.balance()), wallet.name() + " should fund it"
			);
			assertEquals(List.of(MINTED_BALANCE, "25", HISTORY_BALANCE), List.of(plain(legacy.total()),
				plain(legacy.awaitingMint()), plain(legacy.historyNet())),
				wallet.name() + " should show the legacy wallet's total, what awaits its mint and its past"
			);
		}
	}

	private WalletFunds funds(final Wallet wallet, final Path file) throws InterruptedException {
		final WalletLedger janus = new WalletLedger(wallet.service().client(), ZoneOffset.UTC);
		final String read = file.getFileName() + " at " + wallet.name();

		try {
			janus.load(file);
			await(Since.now("Janus was asked for " + read), JANUS_READS, QUICK_POLL,
				() -> janus.state().phase() != LedgerState.Phase.LOADING, "Janus read the wallet",
				"Janus did not read the wallet"
			);
			expect(janus.state().phase() == LedgerState.Phase.LOADED, "Janus could not read " + read + ": "
				+ janus.state().reason()
			);
			return janus.state().funds();
		} finally {
			janus.stop();
		}
	}

	private void keepTheWalletsConnectedWhileOneSeedIsGone() throws InterruptedException {
		first.kill();
		hold(Since.now("the first seed was killed"), ONE_SEED_LEFT, () -> reach().stream()
			.allMatch(Boolean::booleanValue), "The wallets were still on the network",
			"The wallets lost the network with the second seed still there"
		);
	}

	private void loseTheNetworkWhenBothSeedsAreGone() throws InterruptedException {
		second.kill();
		await(Since.now("the second seed was killed"), NETWORK_LOST, () -> reach().stream()
			.noneMatch(Boolean::booleanValue), "The wallets lost the network",
			"The wallets did not notice that both seeds were gone"
		);
	}

	private void reachAgainWhenASeedComesBack() throws InterruptedException {
		final Since asked = Since.now("it was started again");

		first = first.again();
		report("The first seed answered", asked);
		await(Since.now("the first seed answered again"), NETWORK_FOUND, () -> reach().stream()
			.allMatch(Boolean::booleanValue), "The wallets reached the network again",
			"The wallets did not reach the first seed again"
		);
	}

	/* Every tracker is asked on every look, since each judges from how the nodes change from one look to the next. */
	private List<Boolean> reach() {
		return wallets.stream().map(Wallet::reached).toList();
	}

	private boolean walletsReady() {
		wallets.stream().filter(wallet -> wallet.service().state().phase() == Phase.FAILED).findFirst()
			.ifPresent(wallet -> fail(wallet.name() + " failed: " + wallet.service().state().reason()
				+ network()
			));

		return wallets.stream().allMatch(wallet -> wallet.service().state().phase() == Phase.READY);
	}

	private static boolean pinged(final SeedHedgehog seed, final SeedHedgehog other) {
		return listed(seed, other.address()).filter(peer -> peer.nsPing() > 0).isPresent();
	}

	private static Optional<Peer> listed(final SeedHedgehog seed, final String address) {
		return seed.peers().stream().filter(peer -> address.equals(peer.address())).findFirst();
	}

	private void await(final Since since, final Duration deadline, final BooleanSupplier condition,
		final String event, final String failure) throws InterruptedException {

		await(since, deadline, POLL, condition, event, failure);
	}

	/* Waits for the condition, failing with what the network looks like when it does not hold by the deadline. */
	private void await(final Since since, final Duration deadline, final Duration poll,
		final BooleanSupplier condition, final String event, final String failure) throws InterruptedException {

		while (!condition.getAsBoolean()) {
			if (since.took().compareTo(deadline) > 0) {
				fail(failure + " within " + deadline.toSeconds() + " seconds after " + since.what()
					+ network()
				);
			}

			Thread.sleep(poll);
		}

		report(event, since);
	}

	private void expect(final boolean condition, final String failure) {
		if (!condition) {
			fail(failure + network());
		}
	}

	/* Every node holds the mints, and pays the legacy address the history and the mint above the tip alone. */
	private boolean holding(final Set<String> mints) {
		return nodes().allMatch(node -> held(node).equals(mints) && MINTED_BALANCE.equals(balance(node)));
	}

	private Stream<HedgehogClient> nodes() {
		return Stream.concat(Stream.of(first, second).map(SeedHedgehog::client),
			wallets.stream().map(wallet -> wallet.service().client())
		);
	}

	private static Set<String> held(final HedgehogClient node) {
		return node.mints().stream().map(held -> mint(held.address(), held.number(), plain(held.amount())))
			.collect(Collectors.toSet());
	}

	/* The spork keeps a 0x address in lower case. */
	private static String mint(final String address, final long number, final String coins) {
		final String kept = address.startsWith("0x") ? address.toLowerCase(Locale.ROOT) : address;

		return kept + "/" + number + " " + coins;
	}

	private static String balance(final HedgehogClient node) {
		return node.balance(FIRST_ADDRESS).map(AddressBalance::balance).map(NetworkIT::plain).orElse("none");
	}

	private static String plain(final BigDecimal amount) {
		return amount.stripTrailingZeros().toPlainString();
	}

	private void hold(final Since since, final Duration span, final BooleanSupplier condition,
		final String event, final String failure) throws InterruptedException {

		while (since.took().compareTo(span) < 0) {
			if (!condition.getAsBoolean()) {
				fail(failure + " " + since.took().toSeconds() + " seconds after " + since.what()
					+ network()
				);
			}

			Thread.sleep(POLL);
		}

		report(event, since);
	}

	private static void report(final String event, final Since since) {
		System.out.println(event + " " + since.took().toSeconds() + " seconds after " + since.what());
	}

	/*
	 * What each Hedgehog lists as its nodes and mints, and the end of its log, which says why a start, a link or a
	 * mint failed.
	 */
	private String network() {
		final Stream<String> seeds = Stream.of(first, second).filter(Objects::nonNull).map(seed -> node(
			"seed " + seed.address(), seed.client(), seed.log()
		));
		final Stream<String> walletNodes = wallets.stream().map(wallet -> node(wallet.name() + " "
			+ wallet.address() + " (" + state(wallet.service().state()) + ")", wallet.service().client(),
			wallet.log()
		));

		return Stream.concat(seeds, walletNodes)
			.collect(Collectors.joining("\n", "\nWhat each Hedgehog saw:\n", ""));
	}

	private static String state(final HedgehogState state) {
		return state.reason() == null ? state.phase().toString() : state.phase() + ": " + state.reason();
	}

	private static String node(final String name, final HedgehogClient client, final Path log) {
		return name + " lists " + client.peers().map(Object::toString).orElse("nothing, as it does not answer")
			+ "\nholds the mints " + mints(client) + "\nthe end of its log:\n" + tail(log);
	}

	private static String mints(final HedgehogClient client) {
		try {
			return held(client).toString();
		} catch (RuntimeException e) {
			return "it cannot tell, as " + e.getMessage();
		}
	}

	private static String tail(final Path log) {
		try {
			final List<String> lines = new String(Files.readAllBytes(log), StandardCharsets.UTF_8).lines()
				.filter(line -> !line.isBlank()).toList();

			return String.join("\n", lines.subList(Math.max(0, lines.size() - LOG_TAIL), lines.size()));
		} catch (IOException e) {
			return "its log could not be read: " + e;
		}
	}
}

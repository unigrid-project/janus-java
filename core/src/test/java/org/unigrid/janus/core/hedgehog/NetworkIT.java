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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import org.unigrid.janus.core.hedgehog.HedgehogClient.Peer;
import org.unigrid.janus.core.hedgehog.HedgehogState.Phase;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Two seeds and two wallets of the real Hedgehog on the loopback address of this computer, the wallets started by
 * Janus with settings of their own that name both seeds. The network is built once, since each Hedgehog takes its
 * time to start and to connect, and then taken apart seed by seed: the wallets stay on it while one seed is left,
 * lose it once both are gone and find it again when a seed comes back. Whatever goes wrong is told along with the
 * nodes each Hedgehog lists and the end of its log, so that a failure can be understood without running it again.
 */
public class NetworkIT {
	private static final String FIRST_ADDRESS = "HQPjfHhSHs2rt97BrdGjT1BdL3Yg43yhXe";
	private static final String LOOPBACK = "127.0.0.1";
	private static final Duration POLL = Duration.ofSeconds(5);
	private static final int LOG_TAIL = 20;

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
	private Path ledger;
	private String networkKeys;
	private SeedHedgehog first;
	private SeedHedgehog second;

	@BeforeTry
	public void makeALedger() throws IOException, GeneralSecurityException {
		executable = PinnedHedgehog.executable();
		folder = Files.createTempDirectory("network");

		final KeyPair keys = MockBootstrap.keys();

		ledger = folder.resolve("bootstrap.dat");
		networkKeys = MockBootstrap.publicKey(keys);
		MockBootstrap.write(ledger, FIRST_ADDRESS, MockBootstrap.HISTORY, keys);
	}

	/* Every Hedgehog is ended whatever happened, and their homes go with the folder that holds them. */
	@AfterTry
	public void takeTheNetworkDown() throws IOException {
		wallets.forEach(wallet -> wallet.service().stop());
		Stream.of(first, second).filter(Objects::nonNull).forEach(SeedHedgehog::close);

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

		Files.copy(ledger, Files.createDirectories(home.resolve(SeedHedgehog.DATA_FOLDER)).resolve("bootstrap.dat"));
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

	/* Waits for the condition, failing with what the network looks like when it does not hold by the deadline. */
	private void await(final Since since, final Duration deadline, final BooleanSupplier condition,
		final String event, final String failure) throws InterruptedException {

		while (!condition.getAsBoolean()) {
			if (since.took().compareTo(deadline) > 0) {
				fail(failure + " within " + deadline.toSeconds() + " seconds after " + since.what()
					+ network()
				);
			}

			Thread.sleep(POLL);
		}

		report(event, since);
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

	/* What each Hedgehog lists as its nodes and the end of its log, which says why a start or a link failed. */
	private String network() {
		final Stream<String> seeds = Stream.of(first, second).filter(Objects::nonNull).map(seed -> node(
			"seed " + seed.address(), seed.client().peers(), seed.log()
		));
		final Stream<String> walletNodes = wallets.stream().map(wallet -> node(wallet.name() + " "
			+ wallet.address() + " (" + state(wallet.service().state()) + ")", wallet.service().client().peers(),
			wallet.log()
		));

		return Stream.concat(seeds, walletNodes)
			.collect(Collectors.joining("\n", "\nWhat each Hedgehog saw:\n", ""));
	}

	private static String state(final HedgehogState state) {
		return state.reason() == null ? state.phase().toString() : state.phase() + ": " + state.reason();
	}

	private static String node(final String name, final Optional<List<Peer>> peers, final Path log) {
		return name + " lists " + peers.map(Object::toString).orElse("nothing, as it does not answer")
			+ "\nthe end of its log:\n" + tail(log);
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

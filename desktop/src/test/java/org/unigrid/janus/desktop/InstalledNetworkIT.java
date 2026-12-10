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

package org.unigrid.janus.desktop;

import com.microsoft.playwright.Page;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.extension.TestExecutionExceptionHandler;
import org.junit.jupiter.api.io.TempDir;
import org.unigrid.janus.core.ChosenWallet;
import org.unigrid.janus.core.evm.EvmWallet;
import org.unigrid.janus.core.evm.EvmWalletStore;
import org.unigrid.janus.core.evm.Mnemonic;
import org.unigrid.janus.core.evm.SeedVault;
import org.unigrid.janus.core.hedgehog.Board;
import org.unigrid.janus.core.hedgehog.Board.Grant;
import org.unigrid.janus.core.hedgehog.HedgehogClient;
import org.unigrid.janus.core.hedgehog.HedgehogLaunch;
import org.unigrid.janus.core.hedgehog.HedgehogLocation;
import org.unigrid.janus.core.hedgehog.Loopback;
import org.unigrid.janus.core.hedgehog.MockBootstrap;
import org.unigrid.janus.core.hedgehog.PinnedHedgehog;
import org.unigrid.janus.core.hedgehog.SeedHedgehog;
import org.unigrid.janus.core.legacy.LegacyWallet;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Two installed wallets, each in a window of its own, on a network of two seeds of the real Hedgehog on the loopback
 * address of this computer: a legacy wallet and an EVM one. The top bar of each window says the wallet is connected
 * while a seed is there and disconnected once both are gone. In between, the board of the network mints to both
 * wallets, and each dashboard shows what it was minted without being asked to. Each window has a home of its own, so
 * the two share neither the wallet they open on nor Hedgehog's files, and settings of its own that name both seeds.
 * It installs software and opens windows, so it runs only where janus.installed-wallet is true, which only the
 * workflow sets.
 */
@EnabledIfSystemProperty(named = "janus.installed-wallet", matches = "true")
@Timeout(value = 20, unit = TimeUnit.MINUTES)
public class InstalledNetworkIT {
	private static final Path DIST = Path.of("target", "dist").toAbsolutePath();
	private static final Path EVIDENCE = Path.of("target", "installed-wallet", "network").toAbsolutePath();
	private static final String LOOPBACK = "127.0.0.1";
	private static final String PILL = ".app__chip--network .app__state";
	private static final String TOTAL = ".dashboard__total";
	private static final String AWAITING = ".dashboard__awaiting";
	private static final String CONNECTED = "Connected";
	private static final String DISCONNECTED = "Disconnected";
	private static final String ABANDON = "abandon abandon abandon abandon abandon abandon abandon abandon abandon "
		+ "abandon abandon about";
	private static final Duration POLL = Duration.ofSeconds(5);
	private static final String JANUS_LOG = "janus.log";
	private static final int LOG_TAIL = 100;
	private static final int SCRYPT_COST = 16;

	/* The chain of the mocked ledger never moves past its tip, so a legacy mint above it is due and one at it never. */
	private static final int TIP = MockBootstrap.tip(MockBootstrap.HISTORY);

	/*
	 * The pill shows once Hedgehog is ready and has answered, and asks again every ten seconds. On Linux both windows
	 * showed Connected 50 to 56 seconds after they opened and Disconnected 65 to 70 seconds after the seeds were
	 * killed; a window has three minutes for each, as a start depends on the computer more than the rest does.
	 * Hedgehog gets as long to answer as a seed does, since unpacking its runtime is most of its start. A dashboard
	 * asks for new mints every 30 seconds, and the ask after a mint starts the read the next one shows. A Hedgehog
	 * that turns the signed mint away is only sent it again after 3 minutes, so the mints get longer than that.
	 */
	private static final Duration WINDOWS_CONNECT = Duration.ofMinutes(3);
	private static final Duration WINDOWS_DISCONNECT = Duration.ofMinutes(3);
	private static final Duration HEDGEHOG_START = Duration.ofSeconds(60);
	private static final Duration WALLETS_SHOWN = Duration.ofMinutes(1);
	private static final Duration MINTS_SHOWN = Duration.ofMinutes(5);

	/*
	 * Notes in a page when it asks for new mints or to be drawn again and what it is told, and when it is hidden or
	 * shown, as a browser runs the timers of a page that is hidden less often. Only the latest notes are kept. A note
	 * of an ask without one of its answer is an ask that never ended, after which the page asks no more.
	 */
	private static final String WATCH = """
		(() => {
			if (window.notes) {
				return;
			}

			window.notes = [];

			const note = what => {
				window.notes.push(new Date().toISOString() + " " + what);
				window.notes.splice(0, window.notes.length - 40);
			};
			const path = event => event.detail.pathInfo?.requestPath ?? "";
			const watched = event => path(event).includes("/action/wallet-");
			const told = event => !path(event).endsWith("wallet-refresh") ? ""
				: event.detail.xhr.responseText.includes("wallet-status") ? ", something new"
				: ", nothing new";
			const shown = () => note("the page is " + document.visibilityState);

			document.addEventListener("htmx:beforeRequest", event => watched(event)
				&& note("asked " + path(event)));
			document.addEventListener("htmx:afterRequest", event => watched(event)
				&& note("was told " + event.detail.xhr.status + " for " + path(event) + told(event)));
			document.addEventListener("visibilitychange", shown);
			shown();
		})()""";

	private static final String NOTES = """
		() => (window.notes ?? ["nothing, as the page was not watched"]).concat(new Date().toISOString()
			+ " the page is " + document.visibilityState
			+ (document.hasFocus() ? " with" : " without") + " the focus").join("\\n")""";

	/* What a dashboard shows: its total and the line on what awaits a mint, which is gone while nothing does. */
	private record Funds(String total, String awaiting) {
	}

	/* The wallet a window opens on, put into its home before it starts. */
	private interface Choice {
		Path wallet(Path home) throws IOException;
	}

	/*
	 * A window as the test runs it: the installed Janus, the folder its evidence goes to, Hedgehog's log, the port
	 * Hedgehog's REST interface answers on, and what its dashboard is to show before the board mints and after.
	 */
	private record Window(String name, RunningJanus janus, Path evidence, Path hedgehogLog, int restPort,
		Funds unminted, Funds minted) {

		String pill() {
			return text(PILL);
		}

		Funds funds() {
			return new Funds(text(TOTAL).replaceAll("\\s", ""), text(AWAITING).replaceAll("\\s+", " ").strip());
		}

		/* The nodes the Hedgehog of the window lists and the mints it holds, where the window reads its funds. */
		String hedgehog() {
			try (HedgehogClient client = janus.hedgehog(restPort)) {
				return "its own Hedgehog lists " + client.peers().map(Object::toString)
					.orElse("nothing, as it does not answer") + "\nand holds the mints " + mints(client);
			}
		}

		/* What the page noted of its asks for new mints and whether it was shown, and how it stands now. */
		String notes() {
			try {
				return String.valueOf(janus.page().evaluate(NOTES));
			} catch (RuntimeException e) {
				return "nothing, as the page cannot tell: " + e.getMessage();
			}
		}

		private String text(final String selector) {
			return String.join("", janus.page().locator(selector).allTextContents());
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

	@TempDir
	private static Path scratch;

	private static Path launcher;
	private static Path wallet;
	private static String legacyAddress;
	private static EvmWallet evmWallet;
	private static Path ledger;
	private static Board board;
	private static String networkKeys;

	private final List<Window> windows = new ArrayList<>();
	private SeedHedgehog first;
	private SeedHedgehog second;

	@RegisterExtension
	private final TestExecutionExceptionHandler evidence = (context, failure) -> {
		windows.forEach(window -> keepScreenshot(window, failure));
		throw failure;
	};

	/*
	 * The ledger holds the legacy wallet's first address, so that window has a wallet to show while it waits, and is
	 * signed by the first member of the board that mints. The EVM wallet is read without its password.
	 */
	@BeforeAll
	static void installOverAMockedLedger() throws Exception {
		board = Board.of(PinnedHedgehog.executable(), scratch.resolve("board"));
		Files.createDirectories(EVIDENCE);
		wallet = scratch.resolve("wallet.dat");
		ledger = scratch.resolve("bootstrap.dat");

		try (InputStream in = InstalledNetworkIT.class.getResourceAsStream("wallet.dat")) {
			Files.copy(in, wallet);
		}

		legacyAddress = LegacyWallet.addresses(wallet).first();
		evmWallet = EvmWallet.create(Mnemonic.parse(ABANDON), "pw", new SeedVault(new SecureRandom(), SCRYPT_COST));
		networkKeys = board.networkKeys();
		MockBootstrap.write(ledger, legacyAddress, MockBootstrap.HISTORY, board.ledgerKeys());
		launcher = Installation.install(DIST, scratch, EVIDENCE);
	}

	/* The windows go first, as each would otherwise keep a Hedgehog that asks after the seeds. */
	@AfterEach
	void takeTheNetworkDown() {
		try (SeedHedgehog _ = first; SeedHedgehog _ = second) {
			windows.forEach(window -> window.janus().close());
		}
	}

	/* The legacy wallet is minted to above the tip of its chain and at it, which the chain has passed already. */
	@Test
	public void shouldShowEachWindowConnectedWhileASeedIsThereAndDisconnectedOnceBothAreGone() throws Exception {
		startTheSeeds();
		openTheWindows();

		await(Since.now("the windows opened"), WINDOWS_CONNECT, window -> CONNECTED.equals(window.pill()),
			CONNECTED
		);
		await(Since.now("both windows were connected"), WALLETS_SHOWN,
			window -> window.unminted().equals(window.funds()), "their wallets before the board minted"
		);

		final Since asked = Since.now("the board was asked to mint");

		board.mint(first, second, Grant.evm(evmWallet.addresses().getFirst(), Instant.EPOCH, 40),
			Grant.legacy(legacyAddress, TIP + 1, 25), Grant.legacy(legacyAddress, TIP, 7)
		);
		System.out.println("The board minted " + asked.took().toSeconds() + " seconds after " + asked.what());
		await(Since.now("the board minted"), MINTS_SHOWN, window -> window.minted().equals(window.funds()),
			"what the board minted"
		);

		first.kill();
		second.kill();
		await(Since.now("both seeds were killed"), WINDOWS_DISCONNECT, window -> DISCONNECTED.equals(window.pill()),
			DISCONNECTED
		);

		for (final Window window : windows) {
			assertTrue(window.janus().quit(), window.name() + " kept running after its window was closed");
		}
	}

	private void startTheSeeds() {
		first = seed("first-seed");
		second = seed("second-seed");
		first.join(second);
		second.join(first);
	}

	private SeedHedgehog seed(final String name) {
		return Loopback.withFreePorts(2, ports -> SeedHedgehog.start(PinnedHedgehog.executable(),
			scratch.resolve(name), ledger, ports[0], ports[1], networkKeys
		));
	}

	/* The legacy wallet holds 480 from its history; the EVM one holds nothing until the board mints to it. */
	private void openTheWindows() throws IOException, InterruptedException {
		final int[] ports = Loopback.withFreePorts(4, given -> given);

		windows.add(open("legacy-window", 9333, ports[0], ports[1],
			home -> Files.copy(wallet, home.resolve("wallet.dat")), new Funds("480.00", ""),
			new Funds("505.00", "Includes 25.00 UGD awaiting mint")
		));
		windows.add(open("evm-window", 9334, ports[2], ports[3],
			home -> new EvmWalletStore(home.resolve(".janus").resolve("wallets")).save(evmWallet),
			new Funds("0.00", ""), new Funds("40.00", "Includes 40.00 UGD awaiting mint")
		));
	}

	/*
	 * Each window opens on a wallet chosen before, as Janus does on a start after the first, and keeps its files in a
	 * home of its own, where Hedgehog finds the ledger already so that none is downloaded. Hedgehog is the one the
	 * seeds run, so neither window downloads it.
	 */
	private Window open(final String name, final int debuggingPort, final int restPort, final int netPort,
		final Choice choice, final Funds unminted, final Funds minted) throws IOException, InterruptedException {

		final Path home = Files.createDirectories(scratch.resolve(name));
		final Path folder = Files.createDirectories(EVIDENCE.resolve(name));
		final Path hedgehogLog = folder.resolve("hedgehog.log");
		final Map<String, String> settings = new LinkedHashMap<>();

		new ChosenWallet(home.resolve(".janus").resolve("wallet")).remember(choice.wallet(home));
		Files.copy(ledger, Files.createDirectories(SeedHedgehog.dataFolder(home)).resolve("bootstrap.dat"));

		settings.put("user.home", home.toString());
		settings.put(HedgehogLocation.PROPERTY, PinnedHedgehog.executable().toString());
		settings.put(HedgehogLaunch.REST_PORT, Integer.toString(restPort));
		settings.put(HedgehogLaunch.ARGUMENTS, "--nethost=" + LOOPBACK + ",--netport=" + netPort + ",--no-seeds");
		settings.put(HedgehogLaunch.HOME, home.toString());
		settings.put(HedgehogLaunch.NODES, first.address() + "," + second.address());
		settings.put(HedgehogLaunch.LOG, hedgehogLog.toString());
		settings.put(HedgehogLaunch.START_TIMEOUT, Long.toString(HEDGEHOG_START.toSeconds()));

		final RunningJanus janus = RunningJanus.start(launcher, networkKeys, folder.resolve(JANUS_LOG),
			List.of(home), debuggingPort, settings
		);

		watch(name, janus.page());
		return new Window(name, janus, folder, hedgehogLog, restPort, unminted, minted);
	}

	/* Each document the page loads is watched, the one it shows already among them; one that cannot be is tested. */
	private static void watch(final String name, final Page page) {
		try {
			page.addInitScript(WATCH);
			page.evaluate(WATCH);
		} catch (RuntimeException e) {
			System.out.println("The page of " + name + " could not be watched: " + e.getMessage());
		}
	}

	/*
	 * Waits for every window to show what it is to, read off the page as it stands, failing with what the network
	 * looks like when one does not.
	 */
	private void await(final Since since, final Duration deadline, final Predicate<Window> shown, final String what)
		throws InterruptedException {

		while (!windows.stream().allMatch(shown)) {
			if (since.took().compareTo(deadline) > 0) {
				fail("The windows did not all show " + what + " within " + deadline.toSeconds()
					+ " seconds after " + since.what() + network()
				);
			}

			Thread.sleep(POLL);
		}

		System.out.println("Both windows showed " + what + " " + since.took().toSeconds() + " seconds after "
			+ since.what());
	}

	/*
	 * What each seed lists as its nodes and mints, and what each window shows, along with the end of each Hedgehog's
	 * log, what the Hedgehog of each window lists and holds, the end of the log of the window's Janus, and what the
	 * page of the window noted.
	 */
	private String network() {
		final Stream<String> seeds = Stream.of(first, second).map(seed -> "seed " + seed.address() + " lists "
			+ seed.peers() + "\nholds the mints " + mints(seed.client()) + "\nthe end of its log:\n"
			+ tail(seed.log())
		);
		final Stream<String> shown = windows.stream().map(window -> window.name() + " shows "
			+ (window.pill().isEmpty() ? "no pill" : window.pill()) + " and " + window.funds()
			+ "\nthe end of its Hedgehog's log:\n" + tail(window.hedgehogLog()) + "\n" + window.hedgehog()
			+ "\nthe end of its Janus's log:\n" + tail(window.evidence().resolve(JANUS_LOG))
			+ "\nwhat its page noted:\n" + window.notes()
		);

		return Stream.concat(seeds, shown)
			.collect(Collectors.joining("\n", "\nWhat the network looked like:\n", ""));
	}

	private static String mints(final HedgehogClient client) {
		try {
			return client.mints().toString();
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

	private static void keepScreenshot(final Window window, final Throwable failure) {
		try {
			window.janus().screenshot(window.evidence().resolve("window.png"));
		} catch (RuntimeException e) {
			failure.addSuppressed(e);
		}
	}
}

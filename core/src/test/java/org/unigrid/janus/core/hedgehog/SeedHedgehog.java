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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * A Hedgehog of a test's own for other Hedgehogs to join, the way they join a seed. It runs on the loopback
 * address, looks for no seeds itself and trusts the ledger it is given, which it holds from the start instead of
 * downloading one. It keeps all its files, its log among them, in a home that goes when it is closed.
 */
public final class SeedHedgehog implements AutoCloseable {
	private static final String LOOPBACK = "127.0.0.1";
	private static final String TOKEN_VARIABLE = "HEDGEHOG_REST_TOKEN";
	private static final String LEDGER = "bootstrap.dat";
	private static final String SPORKS = "spork.db";
	private static final String LOG = "seed.log";
	private static final Duration START_TIMEOUT = Duration.ofSeconds(60);
	private static final Duration STOP_TIMEOUT = Duration.ofSeconds(5);
	private static final Duration QUIT_TIMEOUT = Duration.ofSeconds(30);
	private static final Duration END_TIMEOUT = Duration.ofSeconds(10);
	private static final Duration REMOVE_TIMEOUT = Duration.ofSeconds(10);
	private static final Duration POLL = Duration.ofMillis(200);
	private static final int LOG_TAIL = 40;

	/* What a start is made of, kept so that a Hedgehog that was killed can be started again as it was. */
	private record Setup(Path executable, Path home, Path ledger, int netPort, HedgehogLaunch launch) {
	}

	private final Process process;
	private final HedgehogClient client;
	private final Setup setup;

	private SeedHedgehog(final Process process, final HedgehogClient client, final Setup setup) {
		this.process = process;
		this.client = client;
		this.setup = setup;
	}

	/**
	 * Starts Hedgehog with its REST interface and its network at these ports, trusting ledgers signed with these
	 * network keys, and returns it once it answers. When it dies as it starts, as it does when one of its ports is
	 * taken, it fails with an IllegalStateException; when it does not answer within a minute, it is ended and fails
	 * with a HedgehogUnavailable. Either failure carries the end of its log and leaves nothing behind.
	 */
	public static SeedHedgehog start(final Path executable, final Path home, final Path ledger, final int restPort,
		final int netPort, final String networkKeys) {

		return start(executable, home, ledger, restPort, netPort, networkKeys, START_TIMEOUT);
	}

	static SeedHedgehog start(final Path executable, final Path home, final Path ledger, final int restPort,
		final int netPort, final String networkKeys, final Duration timeout) {

		final Path root = home.toAbsolutePath();
		final List<String> arguments = List.of("--nethost=" + LOOPBACK, "--netport=" + netPort, "--no-seeds",
			"--network-keys=" + networkKeys
		);
		final Map<String, String> environment = HedgehogLaunch.homeEnvironment(root, System.getProperty("os.name"));

		return start(new Setup(executable, root, ledger, netPort, new HedgehogLaunch(restPort, arguments,
			environment, List.of(), root.resolve(LOG), timeout
		)));
	}

	private static SeedHedgehog start(final Setup setup) {
		final HedgehogClient client = new HedgehogClient(setup.launch().base());
		final Process process;

		try {
			process = launched(setup, client.token());
		} catch (RuntimeException e) {
			client.close();
			throw e;
		}

		return new SeedHedgehog(process, client, setup).answering(setup.launch().startTimeout());
	}

	/* The ledger is in place before Hedgehog starts, since without one it sets out to download the real one. */
	private static Process launched(final Setup setup, final String token) {
		final HedgehogLaunch launch = setup.launch();
		final ProcessBuilder daemon = new ProcessBuilder(HedgehogService.command(setup.executable(), launch));

		launch.addTo(daemon.environment());
		daemon.environment().put(TOKEN_VARIABLE, token);

		try {
			final Path data = Files.createDirectories(dataFolder(setup.home()));

			HedgehogLaunch.makeFolders(launch.environment());

			/* A home started in again has it already, and Windows will not always let it be written over */
			if (Files.notExists(data.resolve(LEDGER))) {
				Files.copy(setup.ledger(), data.resolve(LEDGER));
			}

			return daemon.redirectErrorStream(true)
				.redirectOutput(ProcessBuilder.Redirect.appendTo(launch.logFile().toFile())).start();
		} catch (IOException e) {
			throw new UncheckedIOException("Hedgehog could not be started from " + setup.executable(), e);
		}
	}

	/** The folder Hedgehog on this computer keeps its data in, the ledger among it, when it is given this home. */
	public static Path dataFolder(final Path home) {
		return HedgehogLaunch.dataFolder(home, System.getProperty("os.name"));
	}

	/**
	 * Starts Hedgehog again after it was killed or stopped, at the same ports and in the home it kept, and returns it
	 * once it answers; it fails as a start does. This one is done with then, and only the one returned is to be closed.
	 */
	public SeedHedgehog again() {
		client.close();
		return start(setup);
	}

	public HedgehogClient client() {
		return client;
	}

	/** Where other Hedgehogs reach this one, as host and port. */
	public String address() {
		return LOOPBACK + ":" + setup.netPort();
	}

	/* Hedgehog's command line asks it at its REST port, with the token it was started with. */
	int restPort() {
		return setup.launch().restPort();
	}

	String token() {
		return client.token();
	}

	/** The file all that Hedgehog prints goes to, through every start in its home. */
	public Path log() {
		return setup.launch().logFile();
	}

	/** The file Hedgehog saves the sporks it holds to, from which it takes them again when it starts in its home. */
	public Path sporks() {
		return dataFolder(setup.home()).resolve(SPORKS);
	}

	public void join(final SeedHedgehog other) {
		client.addNode(other.address());
	}

	/** The nodes this Hedgehog knows of, and none while it does not answer. */
	public List<HedgehogClient.Peer> peers() {
		return client.peers().orElse(List.of());
	}

	/** Ends Hedgehog without asking, the way a computer that goes away would, and keeps its home to start again in. */
	public void kill() {
		end(tree());
	}

	/**
	 * Asks Hedgehog to stop, the way its operator would, and keeps its home to start again in once it has ended. One
	 * that does not take the request or is still running after half a minute is ended without asking and fails with
	 * an IllegalStateException, as what it keeps is then not what a stop leaves.
	 */
	public void stop() {
		final List<ProcessHandle> tree = tree();

		if (stopAsked()) {
			awaitExit(tree, QUIT_TIMEOUT);
		}

		final boolean running = tree.stream().anyMatch(ProcessHandle::isAlive);

		end(tree);

		if (running) {
			throw new IllegalStateException("Hedgehog did not stop when asked within " + QUIT_TIMEOUT.toSeconds()
				+ " seconds" + logTail()
			);
		}
	}

	/**
	 * Asks Hedgehog to stop, ends whatever of it is left, and removes its home; a home that cannot be removed fails
	 * with an IllegalStateException that names what is left of it.
	 */
	@Override
	public void close() {
		final List<ProcessHandle> tree = tree();

		if (stopAsked()) {
			awaitExit(tree, STOP_TIMEOUT);
		}

		end(tree);
		client.close();
		remove(setup.home(), tree);
	}

	/* A start that fails leaves nothing behind, so the end of its log goes into the failure before its home goes. */
	private SeedHedgehog answering(final Duration timeout) {
		try {
			awaitAnswer(timeout);
			return this;
		} catch (RuntimeException e) {
			try {
				close();
			} catch (RuntimeException left) {
				e.addSuppressed(left);
			}

			throw e;
		}
	}

	private void awaitAnswer(final Duration timeout) {
		final Instant deadline = Instant.now().plus(timeout);

		while (client.version().isEmpty()) {
			if (!process.isAlive()) {
				throw new IllegalStateException("Hedgehog stopped as it started" + logTail());
			}

			if (Instant.now().isAfter(deadline)) {
				throw new HedgehogUnavailable("Hedgehog did not answer within " + timeout.toSeconds()
					+ " seconds" + logTail(), null
				);
			}

			pause();
		}
	}

	/*
	 * Windows keeps a file while anything has it open, such as a process that is still going away or a scanner that
	 * reads what was written, so the home is tried again for a while before what is left of it goes into a failure.
	 */
	private static void remove(final Path home, final List<ProcessHandle> tree) {
		final Instant deadline = Instant.now().plus(REMOVE_TIMEOUT);

		while (!removed(home)) {
			if (Instant.now().isAfter(deadline)) {
				throw new IllegalStateException("The home of Hedgehog could not be removed within "
					+ REMOVE_TIMEOUT.toSeconds() + " seconds; left in it: " + left(home)
					+ "; its processes still running: "
					+ tree.stream().filter(ProcessHandle::isAlive).map(ProcessHandle::pid).toList()
				);
			}

			pause();
		}
	}

	private static boolean removed(final Path folder) {
		try (Stream<Path> paths = Files.walk(folder)) {
			paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
			return Files.notExists(folder);
		} catch (IOException | UncheckedIOException e) {
			return Files.notExists(folder);
		}
	}

	private static List<Path> left(final Path folder) {
		try (Stream<Path> paths = Files.walk(folder)) {
			return paths.toList();
		} catch (IOException | UncheckedIOException e) {
			return List.of(folder);
		}
	}

	private String logTail() {
		try {
			final List<String> lines = new String(Files.readAllBytes(log()), StandardCharsets.UTF_8)
				.lines().toList();

			return "; the end of its log:\n"
				+ String.join("\n", lines.subList(Math.max(0, lines.size() - LOG_TAIL), lines.size()));
		} catch (IOException e) {
			return "; its log could not be read: " + e;
		}
	}

	/* Hedgehog is ended regardless of what it makes of the request, so a request it does not take is passed over. */
	private boolean stopAsked() {
		try {
			client.stop();
			return true;
		} catch (RuntimeException e) {
			return false;
		}
	}

	/* The launcher and the Hedgehog it runs, taken while the launcher is there to find its children through. */
	private List<ProcessHandle> tree() {
		return Stream.concat(Stream.of(process.toHandle()), process.descendants()).toList();
	}

	/* A child that outlived the launcher can no longer be found through it, so the tree taken earlier is ended too. */
	private void end(final List<ProcessHandle> tree) {
		HedgehogService.destroyAll(process);
		tree.forEach(ProcessHandle::destroyForcibly);
		awaitExit(tree, END_TIMEOUT);
	}

	private static void awaitExit(final List<ProcessHandle> tree, final Duration timeout) {
		CompletableFuture.allOf(tree.stream().map(ProcessHandle::onExit).toArray(CompletableFuture[]::new))
			.completeOnTimeout(null, timeout.toMillis(), TimeUnit.MILLISECONDS).join();
	}

	private static void pause() {
		try {
			Thread.sleep(POLL);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new HedgehogUnavailable("The test was interrupted while it waited on Hedgehog", e);
		}
	}
}

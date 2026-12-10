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

import java.io.Closeable;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import org.unigrid.janus.core.hedgehog.HedgehogClient.Peer;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.unigrid.janus.core.hedgehog.HedgehogServiceTest.gone;

/** Seeds played by the stand-in for Hedgehog, each told what to do through a folder of its own. */
public class SeedHedgehogTest {
	private static final String KEYS = "ab12";
	private static final byte[] LEDGER = "a signed ledger".getBytes(StandardCharsets.UTF_8);

	private Path folder;
	private Path ledger;

	@BeforeTry
	public void makeAFolder() throws IOException {
		folder = Files.createTempDirectory("seed");
		ledger = Files.write(folder.resolve("ledger"), LEDGER);
	}

	@AfterTry
	public void cleanUp() throws IOException {
		try (Stream<Path> paths = Files.walk(folder)) {
			paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
		}
	}

	/* The stand-in answers over TLS, as Hedgehog does. */
	private Path stand(final String name) throws IOException {
		final Path stand = Files.createDirectories(folder.resolve(name));

		Files.createFile(stand.resolve(FakeHedgehog.TLS));
		return stand;
	}

	private Path home(final String name) {
		return folder.resolve(name + "-home");
	}

	private SeedHedgehog start(final Path executable, final String name) {
		return Loopback.withFreePorts(2, ports -> SeedHedgehog.start(executable, home(name), ledger, ports[0],
			ports[1], KEYS
		));
	}

	@Example
	public void shouldStartHedgehogOnLoopbackAsASeedWithTheLedgerItIsGiven() throws IOException {
		final Path stand = stand("seed");
		final int[] ports = Loopback.withFreePorts(2, given -> given);

		try (SeedHedgehog seed = SeedHedgehog.start(FakeHedgehog.install(stand), home("seed"), ledger, ports[0],
			ports[1], KEYS)) {

			assertEquals(Optional.of("fake"), seed.client().version());
			assertEquals("127.0.0.1:" + ports[1], seed.address());
			assertEquals(ports[0], seed.restPort());
			assertEquals(SeedHedgehog.dataFolder(home("seed").toAbsolutePath()).resolve("spork.db"),
				seed.sporks()
			);
			assertEquals("daemon --restport=" + ports[0] + " --nethost=127.0.0.1 --netport=" + ports[1]
				+ " --no-seeds --network-keys=" + KEYS,
				Files.readString(stand.resolve(FakeHedgehog.ARGUMENTS))
			);
			assertArrayEquals(LEDGER, Files.readAllBytes(SeedHedgehog.dataFolder(home("seed"))
				.resolve("bootstrap.dat"))
			);

			final List<String> environment = Files.readAllLines(stand.resolve(FakeHedgehog.ENVIRONMENT));

			HedgehogLaunch.homeEnvironment(home("seed"), System.getProperty("os.name")).forEach((name, value) ->
				assertTrue(environment.stream().anyMatch(seen -> seen.startsWith(name + "=")
					&& seen.endsWith(value)), name + " should end with " + value
				)
			);
		}
	}

	@Example
	public void shouldTellASeedOfAnotherAndListItAmongItsPeers() throws IOException {
		final Path stand = stand("first");

		try (SeedHedgehog first = start(FakeHedgehog.install(stand), "first");
			SeedHedgehog second = start(FakeHedgehog.install(stand("second")), "second")) {

			first.join(second);

			assertEquals(List.of(second.address()), Files.readAllLines(stand.resolve(FakeHedgehog.NODES)));
			assertEquals(List.of(new Peer(second.address(), true, 0)), first.peers());
		}
	}

	@Example
	public void shouldStopHedgehogAndRemoveItsHomeWhenClosed() throws IOException {
		final Path stand = stand("seed");

		start(FakeHedgehog.install(stand), "seed").close();

		assertTrue(gone(stand.resolve(FakeHedgehog.DAEMON_PID)));
		assertFalse(Files.exists(home("seed")));
	}

	@Example
	public void shouldEndEveryProcessOfAHedgehogThatWillNotStopWhenClosed() throws IOException {
		final Path stand = stand("seed");

		Files.createFile(stand.resolve(FakeHedgehog.STOP_REFUSED));
		start(FakeHedgehog.installAsLauncher(stand), "seed").close();

		assertTrue(gone(stand.resolve(FakeHedgehog.DAEMON_PID)), "the Hedgehog its launcher runs is ended too");
		assertFalse(Files.exists(home("seed")));
	}

	/*
	 * A file is held the way a process that is still going away holds one on Windows: there it is kept while it is
	 * open, and elsewhere while its folder takes no change.
	 */
	private static Closeable held(final Path file) throws IOException {
		final Path parent = Files.createDirectories(file.getParent());
		final InputStream open = new FileInputStream(Files.writeString(file, "held").toFile());

		parent.toFile().setWritable(false);
		return () -> {
			parent.toFile().setWritable(true);
			open.close();
		};
	}

	@Example
	public void shouldRemoveTheHomeOnceItsFilesAreLetGoWhenClosed() throws IOException {
		final Path stand = stand("seed");
		final SeedHedgehog seed = start(FakeHedgehog.installAsLauncher(stand), "seed");
		final Closeable held = held(home("seed").resolve("held").resolve("file"));
		final Executor inASecond = CompletableFuture.delayedExecutor(1, TimeUnit.SECONDS);

		try {
			CompletableFuture.runAsync(() -> letGo(held), inASecond);
			seed.close();
		} finally {
			held.close();
		}

		assertFalse(Files.exists(home("seed")));
	}

	@Example
	public void shouldNameWhatIsLeftOfAHomeThatCannotBeRemovedWhenClosed() throws IOException {
		final Path stand = stand("seed");
		final SeedHedgehog seed = start(FakeHedgehog.installAsLauncher(stand), "seed");
		final Path file = home("seed").resolve("held").resolve("file");

		try (Closeable held = held(file)) {
			final IllegalStateException failure = assertThrows(IllegalStateException.class, seed::close);

			assertTrue(failure.getMessage().contains(file.toString()), failure.getMessage());
			assertTrue(gone(stand.resolve(FakeHedgehog.DAEMON_PID)), "Hedgehog is ended all the same");
		}
	}

	private static void letGo(final Closeable held) {
		try {
			held.close();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	@Example
	public void shouldEndEveryProcessButKeepTheHomeWhenKilled() throws IOException {
		final Path stand = stand("seed");

		try (SeedHedgehog seed = start(FakeHedgehog.installAsLauncher(stand), "seed")) {
			seed.kill();

			assertTrue(gone(stand.resolve(FakeHedgehog.DAEMON_PID)));
			assertEquals(Optional.empty(), seed.client().version());
			assertEquals(List.of(), seed.peers());
			assertTrue(Files.exists(SeedHedgehog.dataFolder(home("seed")).resolve("bootstrap.dat")));
		}

		assertFalse(Files.exists(home("seed")));
	}

	@Example
	public void shouldStartAgainAfterAKillAtTheSamePortsAndInTheHomeItKept() throws IOException {
		final Path stand = stand("seed");
		final SeedHedgehog killed = start(FakeHedgehog.installAsLauncher(stand), "seed");
		final String arguments = Files.readString(stand.resolve(FakeHedgehog.ARGUMENTS));

		killed.kill();

		try (SeedHedgehog seed = killed.again()) {
			assertEquals(Optional.of("fake"), seed.client().version());
			assertEquals(killed.address(), seed.address());
			assertEquals(arguments, Files.readString(stand.resolve(FakeHedgehog.ARGUMENTS)));
			assertEquals(List.of("started", "started"), Files.readAllLines(stand.resolve(FakeHedgehog.STARTS)));
			assertEquals(home("seed").toAbsolutePath().resolve("seed.log"), seed.log());
			assertTrue(Files.exists(seed.log()), "it logs in the home it kept");
		}

		assertTrue(gone(stand.resolve(FakeHedgehog.DAEMON_PID)));
		assertFalse(Files.exists(home("seed")));
	}

	@Example
	public void shouldStopWhenAskedAndStartAgainInTheHomeItKept() throws IOException {
		final Path stand = stand("seed");
		final SeedHedgehog stopped = start(FakeHedgehog.installAsLauncher(stand), "seed");

		stopped.stop();

		assertTrue(gone(stand.resolve(FakeHedgehog.DAEMON_PID)));
		assertEquals(Optional.empty(), stopped.client().version());
		assertTrue(Files.exists(SeedHedgehog.dataFolder(home("seed")).resolve("bootstrap.dat")));

		try (SeedHedgehog seed = stopped.again()) {
			assertEquals(Optional.of("fake"), seed.client().version());
			assertEquals(List.of("started", "started"), Files.readAllLines(stand.resolve(FakeHedgehog.STARTS)));
		}

		assertFalse(Files.exists(home("seed")));
	}

	@Example
	public void shouldEndAndFailAHedgehogThatWillNotStopWhenAsked() throws IOException {
		final Path stand = stand("seed");

		Files.createFile(stand.resolve(FakeHedgehog.STOP_REFUSED));

		try (SeedHedgehog seed = start(FakeHedgehog.installAsLauncher(stand), "seed")) {
			final IllegalStateException failure = assertThrows(IllegalStateException.class, seed::stop);

			assertTrue(failure.getMessage().startsWith("Hedgehog did not stop when asked"),
				failure.getMessage()
			);
			assertTrue(gone(stand.resolve(FakeHedgehog.DAEMON_PID)), "it is ended all the same");
			assertTrue(Files.exists(SeedHedgehog.dataFolder(home("seed")).resolve("bootstrap.dat")));
		}
	}

	@Example
	public void shouldFailWithTheEndOfItsLogWhenHedgehogStopsAsItStarts() throws IOException {
		final Path stand = stand("seed");
		final Path executable = FakeHedgehog.install(stand);

		try (StubHedgehog taken = new StubHedgehog()) {
			final int busy = taken.uri().getPort();
			final IllegalStateException failure = assertThrows(IllegalStateException.class,
				() -> SeedHedgehog.start(executable, home("seed"), ledger, busy, Loopback.free(), KEYS)
			);

			assertTrue(failure.getMessage().startsWith("Hedgehog stopped as it started; the end of its log:\n"),
				failure.getMessage()
			);
			assertTrue(failure.getMessage().contains("BindException"), failure.getMessage());
		}

		assertTrue(gone(stand.resolve(FakeHedgehog.DAEMON_PID)));
		assertFalse(Files.exists(home("seed")));
	}

	@Example
	public void shouldStartAgainOnOtherPortsWhenItsPortWasTaken() throws IOException {
		final Path stand = stand("seed");
		final Path executable = FakeHedgehog.install(stand);
		final AtomicInteger starts = new AtomicInteger();

		try (StubHedgehog taken = new StubHedgehog();
			SeedHedgehog seed = Loopback.withFreePorts(2, ports -> SeedHedgehog.start(executable, home("seed"),
				ledger, starts.incrementAndGet() == 1 ? taken.uri().getPort() : ports[0], ports[1], KEYS))) {

			assertEquals(2, starts.get());
			assertEquals(Optional.of("fake"), seed.client().version());
			assertEquals(List.of("started", "started"), Files.readAllLines(stand.resolve(FakeHedgehog.STARTS)));
		}
	}

	@Example
	public void shouldEndAHedgehogThatDoesNotAnswerInTime() throws IOException {
		final Path stand = stand("seed");
		final Path executable = FakeHedgehog.install(stand);
		final int[] ports = Loopback.withFreePorts(2, given -> given);

		Files.createFile(stand.resolve(FakeHedgehog.SILENT));

		final HedgehogUnavailable failure = assertThrows(HedgehogUnavailable.class, () -> SeedHedgehog.start(
			executable, home("seed"), ledger, ports[0], ports[1], KEYS, Duration.ofSeconds(3)
		));

		assertTrue(failure.getMessage().startsWith("Hedgehog did not answer within 3 seconds; the end of its log:"),
			failure.getMessage()
		);
		assertTrue(gone(stand.resolve(FakeHedgehog.DAEMON_PID)));
		assertFalse(Files.exists(home("seed")));
	}
}

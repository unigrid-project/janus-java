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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import org.unigrid.janus.core.hedgehog.Board.Grant;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Which mints of the board outlive the nodes of a test network being stopped, killed and started again, on the
 * Hedgehog Janus is made for. Hedgehog 0.0.9 keeps the sporks it holds in memory and writes them to its home only
 * every three minutes and when it is asked to stop, and hands them to every peer it connects to. So a mint is given
 * back to a node that was away, or killed, as soon as a peer that holds it reaches it again, and a node that is
 * stopped keeps it; but a mint is gone for good once every node that held it is killed before it saved it. Whatever
 * goes wrong is told along with the mints and peers each node lists, when it last saved its sporks and the end of its
 * log.
 */
public class MintSurvivalIT {
	private static final Duration POLL = Duration.ofSeconds(1);
	private static final Duration QUICK_POLL = Duration.ofMillis(200);
	private static final int LOG_TAIL = 20;

	/* Addresses of no wallet, one for each mint, so that every spork the board signs can be told from the others. */
	private static final String AWAY = "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266";
	private static final String STOPPED = "0x70997970C51812dc3A010C7d01b50e0d17dc79C8";
	private static final String KILLED = "0x3C44CdDdB6a900fa2b585dd299e03d12FA4293BC";

	/* Hedgehog 0.0.9 saves its sporks this long after it started and as long after each save, and when it stops. */
	private static final Duration SAVES_EVERY = Duration.ofMinutes(3);

	/*
	 * About twice what each took on Linux: the nodes answered each other's pings 27 to 33 seconds after they were
	 * told of each other, a co-signed spork was on every node at the first look, and a node that came back and was
	 * told of a peer held the mints 28 to 34 seconds after it answered, when it first dialed its peers.
	 */
	private static final Duration NODES_CONNECT = Duration.ofSeconds(70);
	private static final Duration MINTS_SPREAD = Duration.ofSeconds(30);
	private static final Duration MINTS_GIVEN_BACK = Duration.ofSeconds(120);

	/* A moment the test counts from, named as its reports and failures name it. */
	private record Since(Instant at, String what) {
		static Since now(final String what) {
			return new Since(Instant.now(), what);
		}

		Duration took() {
			return Duration.between(at, Instant.now());
		}
	}

	private final List<SeedHedgehog> nodes = new ArrayList<>();
	private Path executable;
	private Path folder;
	private Board board;
	private Path ledger;

	@BeforeTry
	public void makeALedger() throws IOException, GeneralSecurityException {
		executable = PinnedHedgehog.executable();
		folder = Files.createTempDirectory("mints");
		board = Board.of(executable, folder.resolve("board"));
		ledger = folder.resolve("bootstrap.dat");
		MockBootstrap.write(ledger, "HQPjfHhSHs2rt97BrdGjT1BdL3Yg43yhXe", MockBootstrap.HISTORY, board.ledgerKeys());
	}

	/* Every Hedgehog is ended whatever happened, even when another could not be, and their homes go with the folder. */
	@AfterTry
	public void takeTheNetworkDown() throws IOException {
		try {
			sideBySide(nodes.stream().filter(Objects::nonNull).map(node -> node::close));
		} finally {
			try (Stream<Path> paths = Files.walk(folder)) {
				paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
			}
		}
	}

	/*
	 * The third node is away while the board signs, and the second is killed right after; both get the mint from the
	 * first once they are back. The board then mints again at the third, which is stopped right after while the other
	 * two are killed, so that it starts again alone and has only what it saved itself as it stopped.
	 */
	@Example
	public void shouldGiveAMintBackToANodeThatWasAwayAndKeepItThroughAStop() throws InterruptedException {
		final Since joined = startTheNodes(3);

		connect(joined);
		giveTheMintToTheNodesThatWereAway();
		keepTheMintThroughAStop();
	}

	/*
	 * Hedgehog 0.0.9 holds a spork it was given in memory alone until its next save, at most three minutes later, so
	 * a mint is lost from the whole network when every node that holds it is killed before then: none has it when they
	 * start again, and none can give it to another. A Hedgehog that saves a spork as soon as it takes one keeps the
	 * mint and fails this test, which is then to assert that the mint outlives the network being killed.
	 */
	@Example
	public void shouldLoseAMintWhenEveryNodeIsKilledBeforeHedgehogSavesIt() throws InterruptedException {
		final Since started = Since.now("the nodes started");

		connect(startTheNodes(2));
		mint(first(), second(), Grant.evm(KILLED, Instant.EPOCH, 3));
		await(Since.now("the board minted"), MINTS_SPREAD, QUICK_POLL, () -> holding(nodes, KILLED),
			"Every node held the mint", "Not every node held the mint"
		);
		expect(started.took().compareTo(SAVES_EVERY) < 0, "The nodes were up for " + started.took().toSeconds()
			+ " seconds once they held the mint, long enough for Hedgehog to have saved it, so its loss "
			+ "cannot be shown"
		);

		nodes.forEach(SeedHedgehog::kill);
		startAgain(0, 1);
		expect(nodes.stream().allMatch(node -> held(node.client()).isEmpty()), "A node kept a mint it was "
			+ "killed right after, so this Hedgehog saves a spork before it is killed: the mint outlives the "
			+ "network being killed, which is what to assert now"
		);
		report("No node held the mint once every node was killed and started again", started);
	}

	/* The nodes are told of each other at once, as a node that starts with no seeds looks for no peers of its own. */
	private Since startTheNodes(final int count) {
		final Since asked = Since.now("they were started");

		nodes.addAll(Collections.nCopies(count, null));
		sideBySide(IntStream.range(0, count).mapToObj(place -> () -> nodes.set(place, Loopback.withFreePorts(2,
			ports -> SeedHedgehog.start(executable, folder.resolve("node-" + place), ledger, ports[0], ports[1],
				board.networkKeys()
			)
		))));
		report("The nodes answered", asked);
		nodes.forEach(node -> nodes.stream().filter(other -> other != node).forEach(node::join));
		return Since.now("the nodes were told of each other");
	}

	/* A node that does not answer again stays in its place, so that what is left of it is closed with the others. */
	private void startAgain(final int... places) {
		final Since asked = Since.now("they were started again");

		sideBySide(IntStream.of(places).mapToObj(place -> () -> nodes.set(place, nodes.get(place).again())));
		report("The nodes answered again", asked);
	}

	/* The first board key proposes at one node and the second co-signs at the same node or another. */
	private void mint(final SeedHedgehog proposing, final SeedHedgehog cosigning, final Grant grant) {
		final Since asked = Since.now("the board was asked to mint");

		board.mint(proposing, cosigning, grant);
		report("The board minted", asked);
	}

	/* Each Hedgehog takes seconds to start and to stop, so they do side by side, and the first failure waits for all. */
	private static void sideBySide(final Stream<Runnable> tasks) {
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			CompletableFuture.allOf(tasks.map(task -> CompletableFuture.runAsync(task, threads))
				.toArray(CompletableFuture[]::new)).join();
		}
	}

	private void connect(final Since joined) throws InterruptedException {
		await(joined, NODES_CONNECT, POLL, () -> nodes.stream().allMatch(node -> nodes.stream()
			.filter(other -> other != node).allMatch(other -> pinged(node, other))),
			"The nodes answered each other's pings", "The nodes did not answer each other's pings"
		);
	}

	/*
	 * A node that comes back is told of the first node again, as one with seeds of its own finds them, and is handed
	 * every spork the first holds once it has dialed it. Left to wait until the first dials it, a node got the mint 45
	 * to 98 seconds after it answered, as long as the first took to give up its connection to the node that was gone.
	 */
	private void giveTheMintToTheNodesThatWereAway() throws InterruptedException {
		third().kill();
		mint(first(), second(), Grant.evm(AWAY, Instant.EPOCH, 1));
		await(Since.now("the board minted with the third node away"), MINTS_SPREAD, QUICK_POLL,
			() -> holding(nodes.subList(0, 2), AWAY), "The first two nodes held the mint",
			"The first two nodes did not hold the mint"
		);

		second().kill();
		startAgain(1, 2);
		second().join(first());
		third().join(first());
		await(Since.now("the second and third nodes came back"), MINTS_GIVEN_BACK, QUICK_POLL,
			() -> holding(nodes, AWAY), "The nodes that came back held the mint",
			"The nodes that came back were not given the mint"
		);
	}

	/*
	 * Both board keys sign at the third node, which holds the mint at once. Right after the nodes came back, a spork
	 * took up to a minute to reach one of them through the first: a proposal made at the first reached the second a
	 * minute later, and a mint signed at the second reached the third half a minute later.
	 */
	private void keepTheMintThroughAStop() throws InterruptedException {
		mint(third(), third(), Grant.evm(STOPPED, Instant.EPOCH, 2));
		await(Since.now("the board minted again"), MINTS_SPREAD, QUICK_POLL,
			() -> holding(List.of(third()), AWAY, STOPPED), "The third node held both mints",
			"The third node did not hold both mints"
		);

		final Since stopping = Since.now("the third node was asked to stop");

		third().stop();
		first().kill();
		second().kill();
		nodes.set(2, third().again());
		expect(holding(List.of(third()), AWAY, STOPPED), "The third node did not keep the mints through a stop");
		report("The third node held both mints alone once it started again", stopping);
	}

	private SeedHedgehog first() {
		return nodes.get(0);
	}

	private SeedHedgehog second() {
		return nodes.get(1);
	}

	private SeedHedgehog third() {
		return nodes.get(2);
	}

	private static boolean pinged(final SeedHedgehog node, final SeedHedgehog other) {
		return node.peers().stream().anyMatch(peer -> other.address().equals(peer.address()) && peer.nsPing() > 0);
	}

	/* The spork keeps a 0x address in lower case, and the board mints to each address here once. */
	private static boolean holding(final List<SeedHedgehog> holders, final String... addresses) {
		final Set<String> minted = Stream.of(addresses).map(address -> address.toLowerCase(Locale.ROOT))
			.collect(Collectors.toSet());

		return holders.stream().allMatch(node -> held(node.client()).equals(minted));
	}

	private static Set<String> held(final HedgehogClient node) {
		return node.mints().stream().map(Mint::address).collect(Collectors.toSet());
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

	private static void report(final String event, final Since since) {
		System.out.println(event + " " + since.took().toSeconds() + " seconds after " + since.what());
	}

	/* What each node lists as its peers and mints, when it last saved its sporks, and the end of its log. */
	private String network() {
		return nodes.stream().map(MintSurvivalIT::node)
			.collect(Collectors.joining("\n", "\nWhat each Hedgehog saw:\n", ""));
	}

	private static String node(final SeedHedgehog node) {
		return "node " + node.address() + " lists " + node.client().peers().map(Object::toString)
			.orElse("nothing, as it does not answer") + "\nholds the mints " + mints(node.client())
			+ "\nsaved its sporks " + saved(node) + "\nthe end of its log:\n" + tail(node.log());
	}

	private static String mints(final HedgehogClient client) {
		try {
			return held(client).toString();
		} catch (RuntimeException e) {
			return "it cannot tell, as " + e.getMessage();
		}
	}

	private static String saved(final SeedHedgehog node) {
		try {
			return "at " + Files.getLastModifiedTime(node.sporks());
		} catch (IOException e) {
			return "never";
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

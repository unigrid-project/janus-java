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
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The two members of the board of a test network, who sign its ledger and mint with the command line of the pinned
 * Hedgehog: the first proposes the mints at a node and the second co-signs them, after which they count on every
 * node. A member's private key goes to the command line through its environment, so it never shows among the
 * processes, and the command line keeps its files, the runtime its launcher unpacks among them, in a home of its own.
 */
public final class Board {
	private static final String LOOPBACK = "127.0.0.1";
	private static final String KEY_VARIABLE = "HEDGEHOG_BOARD_KEY";
	private static final Pattern DIGEST = Pattern.compile("\"digest\"\\s*:\\s*\"([0-9a-f]{128})\"");
	private static final Duration CALL = Duration.ofMinutes(2);

	/** A mint the board grants an address, as the options of the command line that name it. */
	public record Grant(List<String> options) {
		public Grant {
			options = List.copyOf(options);
		}

		/** Coins to a 0x address at a time, which Hedgehog only takes for a time that has passed when told so. */
		public static Grant evm(final String address, final Instant time, final long coins) {
			final List<String> options = new ArrayList<>(List.of("--address", address, "--time",
				Long.toString(time.getEpochSecond()), "-D", Long.toString(coins)
			));

			if (!time.isAfter(Instant.now())) {
				options.add("--allow-past");
			}

			return new Grant(options);
		}

		/** Coins to a legacy address at a height of the old chain, which only count once the chain is below it. */
		public static Grant legacy(final String address, final int height, final long coins) {
			return new Grant(List.of("--address", address, "--height", Integer.toString(height), "-D",
				Long.toString(coins)
			));
		}
	}

	private final Path executable;
	private final Path home;
	private final KeyPair proposer;
	private final KeyPair cosigner;
	private final Duration timeout;

	Board(final Path executable, final Path home, final KeyPair proposer, final KeyPair cosigner,
		final Duration timeout) {

		this.executable = executable;
		this.home = home.toAbsolutePath();
		this.proposer = proposer;
		this.cosigner = cosigner;
		this.timeout = timeout;
	}

	/** Two new members who sign with this Hedgehog and keep its files in this home. */
	public static Board of(final Path executable, final Path home) throws GeneralSecurityException {
		return new Board(executable, home, MockBootstrap.keys(), MockBootstrap.keys(), CALL);
	}

	/** The keys of the first member, which sign the ledger of the network. */
	public KeyPair ledgerKeys() {
		return proposer;
	}

	/** The public keys of both members, as every Hedgehog of the network is to be told them. */
	public String networkKeys() {
		return MockBootstrap.publicKey(proposer) + "," + MockBootstrap.publicKey(cosigner);
	}

	/** The first member proposes the mints at one node and the second co-signs them at the other. */
	public void mint(final SeedHedgehog proposing, final SeedHedgehog cosigning, final Grant... grants) {
		cosign(cosigning, propose(proposing, grants));
	}

	/** The first member proposes every mint at the node; they count once the proposal of this digest is co-signed. */
	public String propose(final SeedHedgehog node, final Grant... grants) {
		String said = "";

		for (final Grant grant : grants) {
			said = run(node, proposer, grow(grant, firstVersion(node)));
		}

		return digest(said);
	}

	/** The second member co-signs the proposal of this digest at the node; returns what the command line said. */
	public String cosign(final SeedHedgehog node, final String digest) {
		awaitProposal(node, digest);
		return run(node, cosigner, cosign(digest, firstVersion(node)));
	}

	/** The first member co-signs the proposal it made at this node, which takes a second key to count. */
	public String cosignOwnProposal(final SeedHedgehog node, final String digest) {
		return run(node, proposer, cosign(digest, firstVersion(node)));
	}

	/* A proposal reaches the other nodes a moment after it was made, and a node takes no co-signature before then. */
	private void awaitProposal(final SeedHedgehog node, final String digest) {
		final Instant deadline = Instant.now().plus(timeout);

		for (String pending = pending(node); !pending.contains(digest); pending = pending(node)) {
			if (Instant.now().isAfter(deadline)) {
				throw new IllegalStateException(node.address() + " did not hold the proposal " + digest
					+ " within " + timeout.toSeconds() + " seconds; it holds:\n" + pending
				);
			}
		}
	}

	private String pending(final SeedHedgehog node) {
		return run(node, cosigner, List.of("gridspork-pending"));
	}

	/* A node that holds no mint spork yet is only given a first version of one, which a stored one would replace. */
	private static boolean firstVersion(final SeedHedgehog node) {
		return node.client().mints().isEmpty();
	}

	static List<String> grow(final Grant grant, final boolean firstVersion) {
		final List<String> command = new ArrayList<>(List.of("gridspork-grow", "mint-storage"));

		command.addAll(grant.options());

		if (firstVersion) {
			command.add("--first-version");
		}

		return command;
	}

	static List<String> cosign(final String digest, final boolean firstVersion) {
		return firstVersion ? List.of("gridspork-cosign", "--first-version", "MINT_STORAGE", digest)
			: List.of("gridspork-cosign", digest);
	}

	/* The command line checks a member's key against the network keys it is told, as the nodes do. */
	static List<String> line(final Path executable, final int restPort, final String token, final String networkKeys,
		final List<String> command) {

		final List<String> line = new ArrayList<>(List.of(executable.toString(), "cli", "--resthost", LOOPBACK,
			"--restport", Integer.toString(restPort), "--resttoken", token, "--network-keys", networkKeys
		));

		line.addAll(command);
		return line;
	}

	static String privateKey(final KeyPair keys) {
		return privateKey(((ECPrivateKey) keys.getPrivate()).getS());
	}

	/* Hedgehog reads a private key of secp521r1 as 65 bytes of hex, so a short scalar is padded to all of them. */
	static String privateKey(final BigInteger scalar) {
		return String.format("%0130x", scalar);
	}

	/* Every grow of a proposal not yet co-signed prints all of it, so the latest digest is the one to co-sign. */
	static String digest(final String said) {
		final Matcher matcher = DIGEST.matcher(said);
		String digest = null;

		while (matcher.find()) {
			digest = matcher.group(1);
		}

		if (digest == null) {
			throw new IllegalStateException("Hedgehog named no proposal to co-sign:\n" + said);
		}

		return digest;
	}

	private String run(final SeedHedgehog node, final KeyPair member, final List<String> command) {
		return run(line(executable, node.restPort(), node.token(), networkKeys(), command), privateKey(member));
	}

	/* What it says goes to a file, since a pipe nobody reads while it waits could fill up and keep it from ending. */
	String run(final List<String> line, final String key) {
		final Map<String, String> environment = HedgehogLaunch.homeEnvironment(home, System.getProperty("os.name"));

		try {
			final Path said = Files.createTempFile(Files.createDirectories(home), "cli", ".log");
			final ProcessBuilder cli = new ProcessBuilder(line).redirectErrorStream(true)
				.redirectOutput(said.toFile());

			HedgehogLaunch.makeFolders(environment);
			cli.environment().putAll(environment);
			cli.environment().put(KEY_VARIABLE, key);
			return finished(cli.start(), said, String.join(" ", line));
		} catch (IOException e) {
			throw new UncheckedIOException("Hedgehog's command line could not be run from " + executable, e);
		}
	}

	private String finished(final Process process, final Path said, final String line) throws IOException {
		try {
			if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
				HedgehogService.destroyAll(process);
				throw new IllegalStateException(line + " did not finish within " + timeout.toSeconds()
					+ " seconds; it said:\n" + read(said)
				);
			}
		} catch (InterruptedException e) {
			HedgehogService.destroyAll(process);
			Thread.currentThread().interrupt();
			throw new IllegalStateException("The test was interrupted while it waited on " + line, e);
		}

		if (process.exitValue() != 0) {
			throw new IllegalStateException(line + " exited with " + process.exitValue() + ":\n" + read(said));
		}

		return read(said);
	}

	private static String read(final Path said) throws IOException {
		return new String(Files.readAllBytes(said), StandardCharsets.UTF_8);
	}
}

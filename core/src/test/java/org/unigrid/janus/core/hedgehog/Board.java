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

import java.math.BigInteger;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The command lines of the pinned Hedgehog that the board of a test network mints with. */
public final class Board {
	private static final String LOOPBACK = "127.0.0.1";
	private static final Pattern DIGEST = Pattern.compile("\"digest\"\\s*:\\s*\"([0-9a-f]{128})\"");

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

	private Board() {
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
}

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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The command lines the board signs with, and how they are run, played by a small Java program of the test's own. */
public class BoardTest {
	private static final String EVM = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94";
	private static final String LEGACY = "HQPjfHhSHs2rt97BrdGjT1BdL3Yg43yhXe";
	private static final String DIGEST = "ab".repeat(64);
	private static final String KEY = "c0ffee";
	private static final Path JAVA = Path.of(System.getProperty("java.home"), "bin",
		System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java"
	);

	/* Says what it was given in its environment, takes its time and exits with the code it is told. */
	private static final String CLI = """
		class Cli {
			public static void main(String[] args) throws InterruptedException {
				System.getenv().forEach((name, value) -> System.out.println(name + "=" + value));
				Thread.sleep(Long.parseLong(args[1]));
				System.exit(Integer.parseInt(args[0]));
			}
		}
		""";

	@TempDir
	private Path folder;

	@Test
	public void shouldGrantAPastTimeOnlyWhenToldItHasPassed() {
		assertEquals(List.of("--address", EVM, "--time", "0", "-D", "40", "--allow-past"),
			Board.Grant.evm(EVM, Instant.EPOCH, 40).options()
		);
		assertEquals(List.of("--address", EVM, "--time", "4102444800", "-D", "40"),
			Board.Grant.evm(EVM, Instant.parse("2100-01-01T00:00:00Z"), 40).options()
		);
	}

	@Test
	public void shouldGrantALegacyAddressAtAHeightOfTheOldChain() {
		assertEquals(List.of("--address", LEGACY, "--height", "10", "-D", "25"),
			Board.Grant.legacy(LEGACY, 10, 25).options()
		);
	}

	/* The first spork of its kind is signed as a first version until it is co-signed; after that it never is. */
	@Test
	public void shouldGrowAndCosignTheFirstMintSporkAsAFirstVersion() {
		final Board.Grant grant = Board.Grant.legacy(LEGACY, 10, 25);

		assertEquals(List.of("gridspork-grow", "mint-storage", "--address", LEGACY, "--height", "10", "-D", "25",
			"--first-version"), Board.grow(grant, true)
		);
		assertEquals(List.of("gridspork-grow", "mint-storage", "--address", LEGACY, "--height", "10", "-D", "25"),
			Board.grow(grant, false)
		);
		assertEquals(List.of("gridspork-cosign", "--first-version", "MINT_STORAGE", DIGEST),
			Board.cosign(DIGEST, true)
		);
		assertEquals(List.of("gridspork-cosign", DIGEST), Board.cosign(DIGEST, false));
	}

	@Test
	public void shouldAskTheNodeAtItsRestPortWithItsTokenAndTheKeysOfTheNetwork() {
		assertEquals(List.of(JAVA.toString(), "cli", "--resthost", "127.0.0.1", "--restport", "4000", "--resttoken",
			"t0k3n", "--network-keys", "ab,cd", "gridspork-cosign", DIGEST),
			Board.line(JAVA, 4000, "t0k3n", "ab,cd", Board.cosign(DIGEST, false))
		);
	}

	/* Hedgehog reads a private key of 65 bytes, so one whose scalar is short is padded to all of them. */
	@Test
	public void shouldPrintAPrivateKeyInEveryDigitHedgehogReads() throws Exception {
		assertEquals("0".repeat(129) + "1", Board.privateKey(BigInteger.ONE));
		assertEquals("1" + "0".repeat(130), Board.privateKey(BigInteger.TWO.pow(520)));
		assertTrue(Board.privateKey(MockBootstrap.keys()).matches("[0-9a-f]{130,131}"));
	}

	@Test
	public void shouldTrustBothMembersAndSignTheLedgerWithTheFirst() throws Exception {
		final Board board = Board.of(JAVA, folder);
		final String[] keys = board.networkKeys().split(",");

		assertEquals(2, keys.length);
		assertEquals(MockBootstrap.publicKey(board.ledgerKeys()), keys[0]);
		assertTrue(keys[1].matches("[0-9a-f]{262}") && !keys[1].equals(keys[0]));
	}

	/* The launcher writes its progress on the line of the first thing it says, so the digest is looked for anywhere. */
	@Test
	public void shouldTakeTheDigestOfTheLatestProposal() {
		final String said = "Unpacking: [####]\rAccepted\n{ \"digest\" : \"" + "cd".repeat(64) + "\" }\n"
			+ "Accepted\n{\n  \"digest\" : \"" + DIGEST + "\",\n  \"expires\" : 1 }\n";

		assertEquals(DIGEST, Board.digest(said));
		assertTrue(assertThrows(IllegalStateException.class, () -> Board.digest("Accepted"))
			.getMessage().contains("Accepted")
		);
	}

	@Test
	public void shouldRunInItsHomeWithTheKeyInItsEnvironment() throws Exception {
		final String said = board(Duration.ofMinutes(1)).run(cli("0", "0"), KEY);

		assertTrue(said.contains("HEDGEHOG_BOARD_KEY=" + KEY), said);
		HedgehogLaunch.homeEnvironment(folder.resolve("board").toAbsolutePath(), System.getProperty("os.name"))
			.forEach((name, value) -> assertTrue(said.contains(name + "=" + value), name + " in " + said));
	}

	@Test
	public void shouldFailWithWhatItSaidWhenItExitsWithAnError() throws Exception {
		final String failure = assertThrows(IllegalStateException.class,
			() -> board(Duration.ofMinutes(1)).run(cli("2", "0"), KEY)
		).getMessage();

		assertTrue(failure.contains("exited with 2") && failure.contains("HEDGEHOG_BOARD_KEY=" + KEY), failure);
	}

	@Test
	public void shouldEndACallThatDoesNotFinishInTime() throws Exception {
		final String failure = assertThrows(IllegalStateException.class,
			() -> board(Duration.ofSeconds(2)).run(cli("0", "600000"), KEY)
		).getMessage();

		assertTrue(failure.contains("did not finish within 2 seconds"), failure);
	}

	private Board board(final Duration timeout) throws Exception {
		return new Board(JAVA, folder.resolve("board"), MockBootstrap.keys(), MockBootstrap.keys(), timeout);
	}

	private List<String> cli(final String exit, final String millis) throws Exception {
		return List.of(JAVA.toString(), Files.writeString(folder.resolve("Cli.java"), CLI).toString(), exit, millis);
	}
}

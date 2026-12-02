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

package org.unigrid.janus.core.legacy;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

public class BerkeleyFileTest {
	private static final String REFUSAL = " is not a wallet.dat Janus can read: ";
	private static final int PAGE_SIZE = 512;
	private static final int MAIN_META_PAGE = 2;
	private static final int FIRST_LEAF_PAGE = 4;
	private static final Predicate<byte[]> EVERY_VALUE = key -> true;

	static Path fixture(final String name) {
		try {
			return Path.of(BerkeleyFileTest.class.getResource(name).toURI());
		} catch (URISyntaxException e) {
			throw new IllegalStateException(e);
		}
	}

	private static Path copy(final byte[] content) throws IOException {
		final Path file = Files.createTempFile("wallet", ".dat");

		file.toFile().deleteOnExit();
		Files.write(file, content);
		return file;
	}

	private static void assertRefused(final Path file) {
		final IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
			() -> BerkeleyFile.read(file, EVERY_VALUE)
		);

		assertTrue(thrown.getMessage().startsWith(file + REFUSAL), thrown.getMessage());
	}

	private static byte[] headerWithMagic(final int magic) {
		return ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).putInt(12, magic).array();
	}

	@Example
	public void shouldKnowABerkeleyFileByTheMagicOfItsFirstPage() throws IOException {
		assertTrue(BerkeleyFile.holds(fixture("wallet.dat")));
		assertTrue(BerkeleyFile.holds(copy(headerWithMagic(0x061561))), "a hash database is one too");
		assertTrue(BerkeleyFile.holds(copy(headerWithMagic(0x042253))), "so is a queue database");
		assertFalse(BerkeleyFile.holds(fixture("wallet.dump")));
		assertFalse(BerkeleyFile.holds(copy(headerWithMagic(0))));
		assertFalse(BerkeleyFile.holds(copy(new byte[8])), "shorter than a header");
		assertFalse(BerkeleyFile.holds(copy(new byte[0])));
	}

	@Example
	public void shouldReadEveryRecordOfTheMainDatabase() {
		assertEquals(311, BerkeleyFile.read(fixture("wallet.dat"), EVERY_VALUE).size());
	}

	@Example
	public void shouldFollowOverflowPagesForALargeValue() {
		final byte[] key = {8, 'd', 'e', 's', 't', 'd', 'a', 't', 'a', 3, 'b', 'i', 'g'};
		final List<BerkeleyFile.Entry> entries = BerkeleyFile.read(fixture("wallet.dat"), EVERY_VALUE);
		final byte[] value = entries.stream().filter(entry -> Arrays.equals(key, entry.key()))
			.findFirst().orElseThrow().value();
		final byte[] expected = new byte[3003];

		Arrays.fill(expected, (byte) 0xab);
		expected[0] = (byte) 0xfd;
		expected[1] = (byte) 0xb8;
		expected[2] = 0x0b;
		assertArrayEquals(expected, value);
	}

	@Example
	public void shouldLeaveOutTheValuesNobodyAskedFor() {
		final List<BerkeleyFile.Entry> entries = BerkeleyFile.read(fixture("wallet.dat"), key -> false);

		assertEquals(311, entries.size());
		assertTrue(entries.stream().allMatch(entry -> entry.value().length == 0));
	}

	@Example
	public void shouldRefuseAFileThatIsNotBerkeleyDb() throws IOException {
		assertRefused(copy("not a wallet at all, just some text".repeat(40).getBytes()));
	}

	@Example
	public void shouldRefuseAnEmptyFile() throws IOException {
		assertRefused(copy(new byte[0]));
	}

	@Example
	public void shouldRefuseATruncatedFile() throws IOException {
		final byte[] whole = Files.readAllBytes(fixture("wallet.dat"));

		assertRefused(copy(Arrays.copyOf(whole, whole.length / 2)));
	}

	/* Cut at every page in turn, the file is refused somewhere along the way; whatever values were copied out before
	   the cut was reached are wiped, as any of them could have been a private key. */
	@Example
	public void shouldWipeTheValuesReadBeforeTheFileTurnsOutDamaged() throws IOException {
		final byte[] whole = Files.readAllBytes(fixture("wallet.dat"));
		boolean someRead = false;

		for (int length = 512; length < whole.length; length += 512) {
			final Path cut = copy(Arrays.copyOf(whole, length));
			final List<BerkeleyFile.Entry> read = new ArrayList<>();

			assertThrows(IllegalArgumentException.class, () -> BerkeleyFile.read(cut, EVERY_VALUE, read));

			for (final BerkeleyFile.Entry entry : read) {
				assertArrayEquals(new byte[entry.value().length], entry.value(), "cut at " + length);
				someRead |= entry.value().length > 0;
			}
		}

		assertTrue(someRead, "some cut came after values had been read");
	}

	@Example
	public void shouldRefuseAFileTooLargeToMap() throws IOException {
		final Path file = copy(Files.readAllBytes(fixture("wallet.dat")));

		try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
			channel.write(ByteBuffer.wrap(new byte[1]), Integer.MAX_VALUE);
		}

		assertRefused(file);
		Files.delete(file);
	}

	@Example
	public void shouldRefuseAHashDatabase() {
		assertRefused(fixture("hash.dat"));
	}

	@Example
	public void shouldRefuseAnEncryptedFile() {
		assertRefused(fixture("encrypted-file.dat"));
	}

	@Example
	public void shouldRefuseAPageReachedTwice() throws IOException {
		final byte[] content = Files.readAllBytes(fixture("wallet.dat"));
		final ByteBuffer file = ByteBuffer.wrap(content).order(ByteOrder.LITTLE_ENDIAN);
		final int root = file.getInt(MAIN_META_PAGE * PAGE_SIZE + 88);
		final int firstChild = root * PAGE_SIZE + Short.toUnsignedInt(file.getShort(root * PAGE_SIZE + 26));

		file.putInt(firstChild + 4, root);
		assertRefused(copy(content));
	}

	private static ByteBuffer firstLeaf(final byte[] content) {
		final ByteBuffer leaf = ByteBuffer.wrap(content, FIRST_LEAF_PAGE * PAGE_SIZE, PAGE_SIZE).slice()
			.order(ByteOrder.LITTLE_ENDIAN);

		assertEquals(5, leaf.get(25), "the fixture's page " + FIRST_LEAF_PAGE + " should be a leaf");
		return leaf;
	}

	@Example
	public void shouldRefuseTwoEntriesSharingOneItem() throws IOException {
		final byte[] content = Files.readAllBytes(fixture("wallet.dat"));
		final ByteBuffer leaf = firstLeaf(content);

		leaf.putShort(28, leaf.getShort(26));
		assertRefused(copy(content));
	}

	@Example
	public void shouldRefuseAnItemReachingPastItsPage() throws IOException {
		final byte[] content = Files.readAllBytes(fixture("wallet.dat"));
		final ByteBuffer leaf = firstLeaf(content);

		leaf.putShort(Short.toUnsignedInt(leaf.getShort(26)), (short) 100);
		assertRefused(copy(content));
	}

	@Example
	public void shouldRefuseMoreEntriesThanAPageHolds() throws IOException {
		final byte[] content = Files.readAllBytes(fixture("wallet.dat"));

		firstLeaf(content).putShort(20, (short) 250);
		assertRefused(copy(content));
	}

	@Property(tries = 300)
	public void shouldReadOrRefuseADamagedWallet(@ForAll @IntRange(max = 48_127) final int offset,
		@ForAll final byte damage) throws IOException {

		final byte[] content = Files.readAllBytes(fixture("wallet.dat"));

		content[offset] = damage;

		try {
			BerkeleyFile.read(copy(content), EVERY_VALUE);
		} catch (IllegalArgumentException refused) {
			assertTrue(refused.getMessage().contains(REFUSAL), refused.getMessage());
		} catch (RuntimeException e) {
			fail("Damage at " + offset + " gave " + e, e);
		}
	}
}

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

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import net.jqwik.api.Example;
import org.bitcoinj.base.Sha256Hash;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class LegacyCrypterTest {
	/* Bitcoin Core's wallet_crypto_tests: the key and IV its crypter makes from this passphrase, salt and rounds. */
	private static final byte[] CORE_SALT = HexFormat.of().parseHex("0000deadbeef0000");
	private static final byte[] CORE_PASSPHRASE = "test".getBytes(StandardCharsets.US_ASCII);
	private static final int CORE_ROUNDS = 25_000;
	private static final byte[] CORE_KEY = HexFormat.of().parseHex(
		"fc7aba077ad5f4c3a0988d8daa4810d0d4a0e3bcb53af662998898f33df0556a"
	);
	private static final byte[] CORE_IV = HexFormat.of().parseHex("cf2f2691526dd1aa220896fb8bf7c369");

	private static byte[] encrypted(final byte[] plain, final byte[] key, final byte[] iv) throws Exception {
		final Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");

		cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
		return cipher.doFinal(plain);
	}

	/* An anchor outside our own fixtures: a master key encrypted under Core's key and IV opens with Core's passphrase
	   only if the derivation makes that same key and IV. */
	@Example
	public void shouldDeriveTheKeyAndIvOfBitcoinCoresVector() throws Exception {
		final byte[] master = HexFormat.of().parseHex("00112233445566778899aabbccddeeff".repeat(2));
		final MasterKey key = new MasterKey(encrypted(master, CORE_KEY, CORE_IV), CORE_SALT, CORE_ROUNDS);

		assertArrayEquals(master, LegacyCrypter.openMasterKey(key, CORE_PASSPHRASE).orElseThrow());
		assertEquals(Optional.empty(), LegacyCrypter.openMasterKey(key,
			"tesT".getBytes(StandardCharsets.US_ASCII)));
	}

	@Example
	public void shouldOpenEveryKeyUnderOneMasterKeyWithOneOpener() throws Exception {
		final byte[] master = HexFormat.of().parseHex("ab".repeat(32));
		final LegacyCrypter.SecretOpener opener = LegacyCrypter.secretsUnder(master);

		for (final String publicKey : new String[] {"02" + "11".repeat(32), "03" + "22".repeat(32)}) {
			final byte[] pub = HexFormat.of().parseHex(publicKey);
			final byte[] secret = HexFormat.of().parseHex(publicKey.substring(2));
			final byte[] iv = Arrays.copyOf(Sha256Hash.hashTwice(pub), 16);

			assertArrayEquals(secret, opener.open(pub, encrypted(secret, master, iv)).orElseThrow());
		}
	}

	@Example
	public void shouldStopHashingThePassphraseOnceTheThreadIsInterrupted() {
		final MasterKey endless = new MasterKey(new byte[48], CORE_SALT, Integer.MAX_VALUE);

		Thread.currentThread().interrupt();

		try {
			assertThrows(CancellationException.class,
				() -> LegacyCrypter.openMasterKey(endless, CORE_PASSPHRASE));
			assertTrue(Thread.currentThread().isInterrupted(), "the interrupt is left for the caller to see");
		} finally {
			Thread.interrupted();
		}
	}
}

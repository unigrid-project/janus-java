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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import org.unigrid.janus.core.Release;

/**
 * The executable of the Hedgehog release Janus is made for, for the tests that run the real Hedgehog. One already
 * on this computer is used when it is exactly that release; otherwise it is downloaded and checked the way Janus
 * downloads it, once for all the tests of a run and into a folder that goes once they are done. A download that
 * fails fails the test that asked for it.
 */
public final class PinnedHedgehog {
	private static Path executable;

	private PinnedHedgehog() {
	}

	public static synchronized Path executable() {
		if (executable == null) {
			executable = found(new HedgehogRelease()).orElseGet(PinnedHedgehog::downloaded);
		}

		return executable;
	}

	/* Only the pinned bytes count, so a Hedgehog configured for Janus is not taken on trust as it is there. */
	private static Optional<Path> found(final HedgehogRelease release) {
		return new HedgehogLocation(null, null, Objects.requireNonNullElse(System.getenv("PATH"), ""),
			System.getProperty("os.name"), release
		).find();
	}

	private static Path downloaded() {
		try {
			final Path home = Files.createTempDirectory("hedgehog");

			Runtime.getRuntime().addShutdownHook(new Thread(() -> delete(home)));
			return new HedgehogInstaller(new HedgehogRelease(new Release(), System.getProperty("os.name"),
				System.getProperty("os.arch"), home
			)).install(percent -> { });
		} catch (IOException e) {
			throw new UncheckedIOException("No folder could be made to download Hedgehog into", e);
		}
	}

	private static void delete(final Path folder) {
		try (Stream<Path> paths = Files.walk(folder)) {
			paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}

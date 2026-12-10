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

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import lombok.extern.slf4j.Slf4j;
import org.unigrid.janus.core.hedgehog.HedgehogClient.Status;
import org.unigrid.janus.core.hedgehog.HedgehogState.Phase;

/** Gets a Hedgehog ready to answer about the legacy ledger, and says how far along that is. */
@Slf4j
@ApplicationScoped
public class HedgehogService {
	private static final Duration STALL_TIMEOUT = Duration.ofMinutes(5);
	private static final Duration POLL = Duration.ofMillis(200);
	private static final Duration STOP_TIMEOUT = Duration.ofSeconds(5);

	private final HedgehogLocation location;
	private final HedgehogInstaller installer;
	private final HedgehogClient client;
	private final HedgehogLaunch settings;
	private final Path logFile;
	private final Duration startTimeout;
	private final Duration stallTimeout;
	private final ExecutorService worker = Executors.newSingleThreadExecutor(
		Thread.ofPlatform().name("hedgehog").daemon().factory()
	);

	private volatile HedgehogState state = HedgehogState.IDLE;
	private volatile Process started;
	private volatile boolean downloadedHedgehog;
	private boolean stopped;

	@Inject
	public HedgehogService(final HedgehogLocation location, final HedgehogInstaller installer) {
		this(location, installer, HedgehogLaunch.fromProperties(System.getProperties()));
	}

	HedgehogService(final HedgehogLocation location, final HedgehogInstaller installer,
		final HedgehogLaunch settings) {

		this(location, installer, settings, System.getenv());
	}

	/* Of the environment Janus is started with, only the token is read, which Hedgehog is then started with. */
	HedgehogService(final HedgehogLocation location, final HedgehogInstaller installer,
		final HedgehogLaunch settings, final Map<String, String> environment) {

		this(location, installer, HedgehogClient.of(settings.base(), environment), settings, STALL_TIMEOUT);
	}

	HedgehogService(final HedgehogLocation location, final HedgehogInstaller installer, final HedgehogClient client,
		final URI base, final Path logFile, final Duration startTimeout) {

		this(location, installer, client, base, logFile, startTimeout, STALL_TIMEOUT);
	}

	/* With a client of its own, Hedgehog is started at the port of the base and given nothing beyond the standard. */
	HedgehogService(final HedgehogLocation location, final HedgehogInstaller installer, final HedgehogClient client,
		final URI base, final Path logFile, final Duration startTimeout, final Duration stallTimeout) {

		this(location, installer, client, new HedgehogLaunch(base.getPort(), List.of(), Map.of(), List.of(), logFile,
			startTimeout
		), stallTimeout);
	}

	private HedgehogService(final HedgehogLocation location, final HedgehogInstaller installer,
		final HedgehogClient client, final HedgehogLaunch settings, final Duration stallTimeout) {

		this.location = location;
		this.installer = installer;
		this.client = client;
		this.settings = settings;
		this.logFile = settings.logFile();
		this.startTimeout = settings.startTimeout();
		this.stallTimeout = stallTimeout;
	}

	public HedgehogState state() {
		return state;
	}

	/** Whether this run had to download Hedgehog, since the computer had none that is the release Janus needs. */
	public boolean downloadedHedgehog() {
		return downloadedHedgehog;
	}

	/** The client this service asks Hedgehog with, for callers that read the ledger once it is ready. */
	public HedgehogClient client() {
		return client;
	}

	/** Forgets a Hedgehog that was ready but no longer answers, so that the next prepare looks for one again. */
	public synchronized void recheck() {
		if (state.phase() == Phase.READY && client.version().isEmpty()) {
			state = HedgehogState.IDLE;
		}
	}

	/** Starts getting Hedgehog ready unless that is under way or done; after a failure it tries again. */
	public synchronized HedgehogState prepare() {
		if (!stopped && (state.phase() == Phase.IDLE || state.phase() == Phase.FAILED)) {
			state = HedgehogState.STARTING;
			worker.execute(this::bringUp);
		}

		return state;
	}

	/* Whatever goes wrong on the worker ends as FAILED, so a view waiting on it never waits forever. */
	private void bringUp() {
		try {
			if (client.version().isEmpty()) {
				started = kept(launch(location.find().orElseGet(this::install)));
				awaitAnswer(started);
				settings.nodes().forEach(this::addNode);
			}

			state = HedgehogState.ready(signed(ledger()));
		} catch (RuntimeException e) {
			log.warn("Hedgehog could not be made ready", e);
			state = HedgehogState.failed(e.getMessage());
		}
	}

	private static SnapshotInfo signed(final SnapshotInfo snapshot) {
		if (snapshot.signature() != SignatureStatus.SIGNED) {
			throw new IllegalStateException("The ledger is not signed by the Unigrid Foundation");
		}

		return snapshot;
	}

	/* Hedgehog is asked to stop first so it can close its files, and only ended by force if it will not. */
	private void end(final Process process) {
		if (process == null || !process.isAlive()) {
			return;
		}

		/* Whatever Hedgehog makes of the request, it is ended below regardless, so no answer may stop that. */
		try {
			client.stop();
		} catch (RuntimeException e) {
			log.debug("Hedgehog did not take the request to stop", e);
		}

		try {
			if (!process.waitFor(STOP_TIMEOUT)) {
				destroyAll(process);
			}
		} catch (InterruptedException e) {
			destroyAll(process);
			Thread.currentThread().interrupt();
		}
	}

	private Path install() {
		downloadedHedgehog = true;
		state = HedgehogState.downloadingHedgehog(null);

		final Path executable = installer.install(percent -> state = HedgehogState.downloadingHedgehog(percent));

		state = HedgehogState.STARTING;
		return executable;
	}

	/*
	 * The token goes in the environment, as the arguments of a process can be read by every user of the computer.
	 * It goes in after the settings, so that none of them can take its place.
	 */
	private Process launch(final Path executable) {
		final ProcessBuilder daemon = new ProcessBuilder(command(executable, settings));

		settings.addTo(daemon.environment());
		daemon.environment().put(HedgehogClient.TOKEN_VARIABLE, client.token());

		try {
			HedgehogLaunch.makeFolders(settings.environment());
			Files.createDirectories(logFile.getParent());
			return daemon.redirectErrorStream(true)
				.redirectOutput(ProcessBuilder.Redirect.appendTo(logFile.toFile())).start();
		} catch (IOException e) {
			throw new UncheckedIOException("Hedgehog could not be run from " + executable, e);
		}
	}

	/* Hedgehog trusts only the foundation's keys for the ledger unless it is told otherwise, which the installer
	   tests do through the settings to show the installed wallet a ledger of their own. */
	static List<String> command(final Path executable, final HedgehogLaunch settings) {
		final List<String> command = new ArrayList<>(List.of(executable.toString(), "daemon",
			"--restport=" + settings.restPort()
		));

		command.addAll(settings.arguments());
		return command;
	}

	/* A node Hedgehog does not take leaves it with fewer peers, not without the ledger, so getting ready goes on. */
	private void addNode(final String node) {
		try {
			client.addNode(node);
		} catch (RuntimeException e) {
			log.warn("Hedgehog did not take the node {}", node, e);
		}
	}

	private void awaitAnswer(final Process process) {
		final Instant deadline = Instant.now().plus(startTimeout);

		while (client.version().isEmpty()) {
			if (!process.isAlive()) {
				throw new IllegalStateException("Hedgehog stopped as it started; see " + logFile);
			}

			if (Instant.now().isAfter(deadline)) {
				destroyAll(process);
				throw new IllegalStateException("Hedgehog did not answer within " + startTimeout.toSeconds()
					+ " seconds"
				);
			}

			pause();
		}
	}

	/*
	 * A process started while Janus was being stopped would be missed by stop(), which has already
	 * looked, so it is ended here instead of being handed on.
	 */
	private synchronized Process kept(final Process process) {
		if (stopped) {
			destroyAll(process);
			throw new IllegalStateException("Janus is shutting down");
		}

		return process;
	}

	/*
	 * The released Hedgehog is a launcher that runs the real one as a child of its own, so ending the
	 * launcher alone would leave Hedgehog behind. The children are taken first, while they can still be
	 * found through their parent.
	 */
	static void destroyAll(final Process process) {
		final List<ProcessHandle> children = process.descendants().toList();

		process.destroyForcibly();
		children.forEach(ProcessHandle::destroyForcibly);
	}

	private static void pause() {
		try {
			Thread.sleep(POLL.toMillis());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Janus is shutting down", e);
		}
	}

	@PreDestroy
	public void stop() {
		synchronized (this) {
			stopped = true;
		}

		worker.shutdownNow();

		end(started);
		client.close();
	}

	/*
	 * A Hedgehog with no ledger downloads one by itself and says how far it has got. Once it says it is not
	 * downloading, the ledger is given a moment to be taken up, and after that there will be none. A download
	 * whose percentage stops moving is given up on, since Hedgehog would otherwise be waited on forever.
	 */
	private SnapshotInfo ledger() {
		Instant deadline = Instant.now().plus(startTimeout);
		Instant moved = Instant.now();
		Integer reached = null;

		while (true) {
			try {
				return client.snapshot();
			} catch (SnapshotMissing e) {
				final Optional<Status> status = client.status();
				final Optional<Status> busy = status.filter(Status::downloading);

				if (busy.isPresent()) {
					final Integer progress = busy.get().progress();

					if (progress == null || !progress.equals(reached)) {
						reached = progress;
						moved = Instant.now();
					} else if (Instant.now().isAfter(moved.plus(stallTimeout))) {
						throw new IllegalStateException(
							"The ledger download stalled at " + progress + "%; see " + logFile, e
						);
					}

					state = HedgehogState.fetching(progress);
					deadline = Instant.now().plus(startTimeout);
				} else if (Instant.now().isAfter(deadline)) {
					final String failure = "The legacy ledger could not be downloaded" + why(status);

					throw new IllegalStateException(failure + "; see " + logFile, e);
				}

				pause();
			}
		}
	}

	/* Hedgehog tries a failed download again, so the reason it gives only ends the wait and never cuts it short. */
	private static String why(final Optional<Status> status) {
		return status.flatMap(Status::failure).map(reason -> ": " + reason).orElse("");
	}
}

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
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Properties;

/**
 * How Janus starts Hedgehog: the port its REST interface answers on, the arguments it gets after that port, what
 * goes into its environment, the nodes it is told of once it answers, where it logs and how long it has to answer.
 * Unless it is told otherwise, Janus starts Hedgehog the way it always has.
 */
public record HedgehogLaunch(int restPort, List<String> arguments, Map<String, String> environment,
	List<String> nodes, Path logFile, Duration startTimeout) {

	public static final String REST_PORT = "janus.hedgehog.rest-port";
	public static final String ARGUMENTS = "janus.hedgehog.arguments";
	public static final String NETWORK_KEYS = "janus.hedgehog.network-keys";
	public static final String HOME = "janus.hedgehog.home";
	public static final String NODES = "janus.hedgehog.nodes";
	public static final String LOG = "janus.hedgehog.log";
	public static final String START_TIMEOUT = "janus.hedgehog.start-timeout";

	private static final Duration STANDARD_START_TIMEOUT = Duration.ofSeconds(30);
	private static final int HIGHEST_PORT = 65535;
	private static final String JAVA_OPTIONS = "JAVA_TOOL_OPTIONS";
	private static final String ROAMING = "APPDATA";
	private static final String LOCAL = "LOCALAPPDATA";

	public HedgehogLaunch {
		arguments = List.copyOf(arguments);
		environment = Map.copyOf(environment);
		nodes = List.copyOf(nodes);
	}

	/** Hedgehog as Janus has always started it. */
	public static HedgehogLaunch standard() {
		return standard(System.getProperty("user.home"));
	}

	private static HedgehogLaunch standard(final String userHome) {
		return new HedgehogLaunch(HedgehogClient.LOCAL.getPort(), List.of(), Map.of(), List.of(),
			Path.of(userHome, ".janus", "hedgehog.log"), STANDARD_START_TIMEOUT
		);
	}

	/**
	 * The settings these properties give, and the standard ones for everything they leave out. Lists are separated
	 * by commas, so no argument can hold one; the network keys, which do, have a property of their own and come
	 * before the other arguments. A setting that is given but cannot be used is refused, naming its property.
	 */
	public static HedgehogLaunch fromProperties(final Properties properties) {
		final HedgehogLaunch standard = standard(properties.getProperty("user.home"));
		final String networkKeys = properties.getProperty(NETWORK_KEYS);
		final List<String> arguments = new ArrayList<>();
		final List<String> nodes = setting(properties, NODES).map(value -> list(NODES, value)).orElse(List.of());

		if (networkKeys != null) {
			arguments.add("--network-keys=" + networkKeys);
		}

		arguments.addAll(setting(properties, ARGUMENTS).map(value -> list(ARGUMENTS, value)).orElse(List.of()));
		nodes.forEach(HedgehogLaunch::checkNode);

		return new HedgehogLaunch(
			setting(properties, REST_PORT).map(value -> port(REST_PORT, value)).orElse(standard.restPort()),
			arguments,
			setting(properties, HOME).map(value -> homeEnvironment(path(HOME, value).toAbsolutePath(),
				properties.getProperty("os.name"))
			).orElse(Map.of()),
			nodes,
			setting(properties, LOG).map(value -> path(LOG, value)).orElse(standard.logFile()),
			setting(properties, START_TIMEOUT).map(HedgehogLaunch::seconds).orElse(standard.startTimeout())
		);
	}

	/** Where Hedgehog's REST interface answers, which is always on this computer. */
	public URI base() {
		return URI.create("https://127.0.0.1:" + restPort);
	}

	/**
	 * The environment that makes Hedgehog keep its data under this home: its ledger and its sporks, and on Linux and
	 * Windows the runtime its launcher unpacks too. On Linux the data home of the XDG base directories moves both the
	 * launcher and the Java it runs. On macOS Java is told its home outright, while the launcher unpacks into the
	 * home of the user. On Windows both find the per-user folders through the profile, so the profile moves, and the
	 * folders are named where Windows has them under it; Java is told its home as well.
	 */
	static Map<String, String> homeEnvironment(final Path home, final String osName) {
		final String javaHome = "-Duser.home=\"" + home + "\"";

		if (windows(osName)) {
			return Map.of("USERPROFILE", home.toString(), ROAMING, roaming(home).toString(),
				LOCAL, local(home).toString(), JAVA_OPTIONS, javaHome
			);
		}

		if (mac(osName)) {
			return Map.of("HOME", home.toString(), JAVA_OPTIONS, javaHome);
		}

		return Map.of("XDG_DATA_HOME", home.toString());
	}

	/**
	 * The folder Hedgehog keeps its data in, the ledger among it, when it runs with the environment of this home: the
	 * user data folder of the platform, in which Hedgehog names its own in lower case on Linux and after its author
	 * as well on Windows.
	 */
	static Path dataFolder(final Path home, final String osName) {
		if (windows(osName)) {
			return roaming(home).resolve("Unigrid").resolve("Hedgehog");
		}

		if (mac(osName)) {
			return home.resolve("Library").resolve("Application Support").resolve("Hedgehog");
		}

		return home.resolve("hedgehog");
	}

	/**
	 * Makes the per-user folders this environment moves to, which have to be there before Hedgehog starts: the call
	 * that finds them on Windows fails for one that is missing.
	 */
	static void makeFolders(final Map<String, String> environment) throws IOException {
		for (final String folder : List.of(ROAMING, LOCAL)) {
			if (environment.containsKey(folder)) {
				Files.createDirectories(Path.of(environment.get(folder)));
			}
		}
	}

	private static Path roaming(final Path home) {
		return home.resolve("AppData").resolve("Roaming");
	}

	private static Path local(final Path home) {
		return home.resolve("AppData").resolve("Local");
	}

	private static boolean mac(final String osName) {
		final String os = osName.toLowerCase(Locale.ROOT);

		return os.contains("mac") || os.contains("darwin");
	}

	/* Darwin, which holds "win" too, is macOS. */
	private static boolean windows(final String osName) {
		return !mac(osName) && osName.toLowerCase(Locale.ROOT).contains("win");
	}

	/**
	 * Puts these settings into the environment Hedgehog is started with, in place of what it would inherit, except
	 * for the Java options: those of the Janus that starts Hedgehog are kept, and these follow them.
	 */
	void addTo(final Map<String, String> inherited) {
		environment.forEach((name, value) -> inherited.merge(name, value, (before, added) ->
			JAVA_OPTIONS.equals(name) && !before.isBlank() ? before + " " + added : added
		));
	}

	private static Optional<String> setting(final Properties properties, final String property) {
		final Optional<String> value = Optional.ofNullable(properties.getProperty(property)).map(String::strip);

		if (value.filter(String::isEmpty).isPresent()) {
			throw new IllegalArgumentException(property + " is given but empty");
		}

		return value;
	}

	private static List<String> list(final String property, final String value) {
		final List<String> items = Arrays.stream(value.split(",", -1)).map(String::strip).toList();

		if (items.contains("")) {
			throw new IllegalArgumentException(property + " holds an empty item: " + value);
		}

		return items;
	}

	private static int port(final String property, final String value) {
		final long port = number(value).orElse(0);

		if (port < 1 || port > HIGHEST_PORT) {
			throw new IllegalArgumentException(property + " holds " + value + ", which is no port");
		}

		return (int) port;
	}

	private static void checkNode(final String node) {
		final int colon = node.lastIndexOf(':');

		if (colon <= 0) {
			throw new IllegalArgumentException(NODES + " holds " + node + ", which is no host and port");
		}

		port(NODES, node.substring(colon + 1));
	}

	private static Path path(final String property, final String value) {
		try {
			return Path.of(value);
		} catch (InvalidPathException e) {
			throw new IllegalArgumentException(property + " holds " + value + ", which is no path", e);
		}
	}

	private static Duration seconds(final String value) {
		final long seconds = number(value).orElse(0);

		if (seconds < 1) {
			throw new IllegalArgumentException(START_TIMEOUT + " holds " + value
				+ ", which is no number of seconds"
			);
		}

		return Duration.ofSeconds(seconds);
	}

	/* Something that is no whole number counts as none, and is refused along with the numbers that are no use. */
	private static OptionalLong number(final String value) {
		try {
			return OptionalLong.of(Long.parseLong(value));
		} catch (NumberFormatException e) {
			return OptionalLong.empty();
		}
	}
}

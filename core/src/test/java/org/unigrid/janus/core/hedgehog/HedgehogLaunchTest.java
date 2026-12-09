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

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import net.jqwik.api.Example;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class HedgehogLaunchTest {
	private static final String USER_HOME = "/home/someone";

	private static Properties settings(final String... pairs) {
		final Properties settings = new Properties();

		settings.setProperty("user.home", USER_HOME);

		for (int i = 0; i < pairs.length; i += 2) {
			settings.setProperty(pairs[i], pairs[i + 1]);
		}

		return settings;
	}

	private static void assertRefused(final String property, final String value) {
		final IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
			() -> HedgehogLaunch.fromProperties(settings(property, value)), property + "=" + value
		);

		assertTrue(thrown.getMessage().contains(property), thrown.getMessage());
	}

	@Example
	public void shouldStartHedgehogTheWayJanusAlwaysHasUnlessToldOtherwise() {
		assertEquals(new HedgehogLaunch(52884, List.of(), Map.of(), List.of(),
			Path.of(System.getProperty("user.home"), ".janus", "hedgehog.log"), Duration.ofSeconds(30)
		), HedgehogLaunch.standard());
		assertEquals(HedgehogClient.LOCAL, HedgehogLaunch.standard().base());
	}

	@Example
	public void shouldTakeTheStandardSettingsFromPropertiesThatGiveNone() {
		assertEquals(new HedgehogLaunch(52884, List.of(), Map.of(), List.of(),
			Path.of(USER_HOME, ".janus", "hedgehog.log"), Duration.ofSeconds(30)
		), HedgehogLaunch.fromProperties(settings()));
	}

	@Example
	public void shouldAskHedgehogOnThisComputerAtTheRestPortItIsGiven() {
		final HedgehogLaunch launch = HedgehogLaunch.fromProperties(settings(HedgehogLaunch.REST_PORT, "47200"));

		assertEquals(47200, launch.restPort());
		assertEquals(URI.create("https://127.0.0.1:47200"), launch.base());
	}

	@Example
	public void shouldReadTheArgumentsOneAfterAnother() {
		assertEquals(List.of("--nethost=127.0.0.1", "--netport=47111", "--no-seeds"), HedgehogLaunch.fromProperties(
			settings(HedgehogLaunch.ARGUMENTS, "--nethost=127.0.0.1, --netport=47111,--no-seeds")
		).arguments());
	}

	@Example
	public void shouldPutTheNetworkKeysBeforeTheOtherArguments() {
		assertEquals(List.of("--network-keys=ab,cd", "--no-seeds"), HedgehogLaunch.fromProperties(
			settings(HedgehogLaunch.NETWORK_KEYS, "ab,cd", HedgehogLaunch.ARGUMENTS, "--no-seeds")
		).arguments());
	}

	@Example
	public void shouldReadTheNodesToTellHedgehogOf() {
		assertEquals(List.of("127.0.0.1:47111", "127.0.0.1:47112"), HedgehogLaunch.fromProperties(
			settings(HedgehogLaunch.NODES, "127.0.0.1:47111, 127.0.0.1:47112")
		).nodes());
	}

	@Example
	public void shouldReadWhereHedgehogLogs() {
		final Path log = Path.of(USER_HOME, "network", "hedgehog-1.log");

		assertEquals(log, HedgehogLaunch.fromProperties(settings(HedgehogLaunch.LOG, log.toString())).logFile());
	}

	@Example
	public void shouldReadHowManySecondsHedgehogHasToAnswer() {
		assertEquals(Duration.ofSeconds(90),
			HedgehogLaunch.fromProperties(settings(HedgehogLaunch.START_TIMEOUT, "90")).startTimeout()
		);
	}

	@Example
	public void shouldMoveTheDataHomeOfHedgehogOnLinux() {
		final Path home = Path.of(USER_HOME, "network", "one");

		assertEquals(Map.of("XDG_DATA_HOME", home.toString()), HedgehogLaunch.homeEnvironment(home, "Linux"));
		assertEquals(Map.of("XDG_DATA_HOME", home.toString()), HedgehogLaunch.homeEnvironment(home, "FreeBSD"));
	}

	@Example
	public void shouldMoveTheDataHomeOfHedgehogOnMacOs() {
		final Path home = Path.of(USER_HOME, "network", "one");

		assertEquals(Map.of("HOME", home.toString(), "JAVA_TOOL_OPTIONS", "-Duser.home=\"" + home + "\""),
			HedgehogLaunch.homeEnvironment(home, "Mac OS X")
		);
		assertEquals(HedgehogLaunch.homeEnvironment(home, "Mac OS X"),
			HedgehogLaunch.homeEnvironment(home, "Darwin")
		);
	}

	/* Windows resolves the per-user folders from the profile, so they are moved with it and kept where it has them. */
	@Example
	public void shouldMoveTheDataHomeOfHedgehogOnWindows() {
		final Path home = Path.of(USER_HOME, "network", "one");
		final Path appData = home.resolve("AppData");

		assertEquals(Map.of("USERPROFILE", home.toString(), "APPDATA", appData.resolve("Roaming").toString(),
			"LOCALAPPDATA", appData.resolve("Local").toString(),
			"JAVA_TOOL_OPTIONS", "-Duser.home=\"" + home + "\""
		), HedgehogLaunch.homeEnvironment(home, "Windows 11"));
	}

	/* Hedgehog names its data folder in lower case on Linux and after its author as well on Windows. */
	@Example
	public void shouldFindTheDataOfHedgehogWhereItKeepsItUnderTheHome() {
		final Path home = Path.of(USER_HOME, "network", "one");

		assertEquals(home.resolve("hedgehog"), HedgehogLaunch.dataFolder(home, "Linux"));
		assertEquals(home.resolve("hedgehog"), HedgehogLaunch.dataFolder(home, "FreeBSD"));
		assertEquals(home.resolve("Library").resolve("Application Support").resolve("Hedgehog"),
			HedgehogLaunch.dataFolder(home, "Mac OS X")
		);
		assertEquals(HedgehogLaunch.dataFolder(home, "Mac OS X"), HedgehogLaunch.dataFolder(home, "Darwin"));
		assertEquals(home.resolve("AppData").resolve("Roaming").resolve("Unigrid").resolve("Hedgehog"),
			HedgehogLaunch.dataFolder(home, "Windows 11")
		);
	}

	@Example
	public void shouldPutTheDataHomeItIsGivenInTheEnvironment() {
		final Path home = Path.of(USER_HOME, "network", "one").toAbsolutePath();
		final Properties settings = settings(HedgehogLaunch.HOME, home.toString(), "os.name", "Linux");

		assertEquals(Map.of("XDG_DATA_HOME", home.toString()),
			HedgehogLaunch.fromProperties(settings).environment()
		);
	}

	@Example
	public void shouldPutItsEntriesInTheEnvironmentInPlaceOfThoseInherited() {
		final Map<String, String> environment = new HashMap<>(Map.of("XDG_DATA_HOME", "/elsewhere", "PATH", "/bin"));

		launch(Map.of("XDG_DATA_HOME", "/network/one")).addTo(environment);
		assertEquals(Map.of("XDG_DATA_HOME", "/network/one", "PATH", "/bin"), environment);
	}

	/* Janus may itself have been started with Java options, which Hedgehog's Java inherits and has to keep. */
	@Example
	public void shouldAddItsJavaOptionsAfterThoseInherited() {
		final Map<String, String> environment = new HashMap<>(Map.of("JAVA_TOOL_OPTIONS", "-Dinherited=yes"));

		launch(Map.of("JAVA_TOOL_OPTIONS", "-Duser.home=/network/one")).addTo(environment);
		assertEquals(Map.of("JAVA_TOOL_OPTIONS", "-Dinherited=yes -Duser.home=/network/one"), environment);

		final Map<String, String> blank = new HashMap<>(Map.of("JAVA_TOOL_OPTIONS", " "));

		launch(Map.of("JAVA_TOOL_OPTIONS", "-Duser.home=/network/one")).addTo(blank);
		assertEquals(Map.of("JAVA_TOOL_OPTIONS", "-Duser.home=/network/one"), blank);
	}

	private static HedgehogLaunch launch(final Map<String, String> environment) {
		return new HedgehogLaunch(52884, List.of(), environment, List.of(), Path.of("hedgehog.log"),
			Duration.ofSeconds(30)
		);
	}

	@Example
	public void shouldRefuseARestPortThatIsNoPort() {
		for (final String port : List.of("hedgehog", "0", "-1", "65536", "4.5")) {
			assertRefused(HedgehogLaunch.REST_PORT, port);
		}
	}

	@Example
	public void shouldRefuseASettingThatIsEmpty() {
		for (final String property : List.of(HedgehogLaunch.REST_PORT, HedgehogLaunch.ARGUMENTS, HedgehogLaunch.HOME,
			HedgehogLaunch.NODES, HedgehogLaunch.LOG, HedgehogLaunch.START_TIMEOUT)) {

			assertRefused(property, "");
			assertRefused(property, " ");
		}
	}

	@Example
	public void shouldRefuseAnEmptyArgument() {
		assertRefused(HedgehogLaunch.ARGUMENTS, "--no-seeds,,--nethost=127.0.0.1");
		assertRefused(HedgehogLaunch.ARGUMENTS, "--no-seeds,");
	}

	@Example
	public void shouldRefuseANodeThatIsNoHostAndPort() {
		for (final String node : List.of("127.0.0.1", ":47111", "127.0.0.1:", "127.0.0.1:node", "127.0.0.1:70000",
			"127.0.0.1:47111,")) {

			assertRefused(HedgehogLaunch.NODES, node);
		}
	}

	@Example
	public void shouldRefuseAStartTimeoutThatIsNoNumberOfSeconds() {
		for (final String seconds : List.of("soon", "0", "-30", "1.5")) {
			assertRefused(HedgehogLaunch.START_TIMEOUT, seconds);
		}
	}
}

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
	public void shouldRefuseARestPortThatIsNoPort() {
		for (final String port : List.of("hedgehog", "0", "-1", "65536", "4.5")) {
			assertRefused(HedgehogLaunch.REST_PORT, port);
		}
	}

	@Example
	public void shouldRefuseASettingThatIsEmpty() {
		for (final String property : List.of(HedgehogLaunch.REST_PORT, HedgehogLaunch.ARGUMENTS,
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

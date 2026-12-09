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
import java.math.BigDecimal;
import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import org.unigrid.janus.core.hedgehog.HedgehogClient.Peer;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class HedgehogClientTest {
	private static final String ADDRESS = "HQPjfHhSHs2rt97BrdGjT1BdL3Yg43yhXe";
	private static final String BALANCE_PATH = "/bootstrap/address/" + ADDRESS;
	private static final String SNAPSHOT = """
		{"tipHash":"ffa055384cc3d357e7f3e424464f62f538f0973fc54d48eade8c5bb8ab747b52","tipHeight":3172666,
		"addressCount":28431,"entryCount":16799121,"transactionCount":9123456,
		"totalUnspent":15900032.04557988,"zerocoinMinted":67961,"built":"2026-09-14T10:15:30Z",
		"signature":"SIGNED"}""";

	/* A node as Hedgehog 0.0.9 lists it, which says nothing of whether it is connected. */
	private static final String NODE = """
		{"address":"127.0.0.1:47111","details":{"protocols":null,"version":0},"nsPing":2551150,"me":false,\
		"uri":"/127.0.0.1:47111"}""";

	private StubHedgehog hedgehog;
	private HedgehogClient client;

	@BeforeTry
	public void startAHedgehog() throws IOException {
		hedgehog = new StubHedgehog();
		client = new HedgehogClient(hedgehog.uri(), Duration.ofSeconds(2));
	}

	@AfterTry
	public void stopIt() {
		client.close();
		hedgehog.close();
	}

	@Example
	public void shouldReadTheSnapshotHedgehogHolds() {
		hedgehog.answer("/bootstrap", 200, SNAPSHOT);

		final SnapshotInfo snapshot = client.snapshot();

		assertEquals(3172666, snapshot.tipHeight());
		assertEquals(new BigDecimal("15900032.04557988"), snapshot.totalUnspent());
		assertEquals(Instant.parse("2026-09-14T10:15:30Z"), snapshot.built());
		assertEquals(SignatureStatus.SIGNED, snapshot.signature());
	}

	@Example
	public void shouldReadTheBalanceOfAnAddress() {
		hedgehog.answer(BALANCE_PATH, 200,
			"{\"address\":\"" + ADDRESS + "\",\"balance\":1250.5,\"transactionCount\":17}"
		);

		assertEquals(Optional.of(new AddressBalance(ADDRESS, new BigDecimal("1250.5"), 17)),
			client.balance(ADDRESS)
		);
	}

	@Example
	public void shouldAnswerNothingForAnAddressTheLedgerNeverSaw() {
		assertEquals(Optional.empty(), client.balance(ADDRESS));
	}

	@Example
	public void shouldReadAPageOfTransactions() {
		hedgehog.answer(BALANCE_PATH + "/transactions", 200, """
			[{"transaction":"ab01","time":"2018-09-04T12:00:00Z","height":5,"amount":100,"kind":"RECEIVED"},
			{"transaction":"cd02","time":"2018-09-05T12:00:00Z","height":9,"amount":-40.25,"kind":"SENT"}]""");

		final List<AddressTransaction> page = client.transactions(ADDRESS, 50, 25);

		assertEquals(List.of(
			new AddressTransaction("ab01", Instant.parse("2018-09-04T12:00:00Z"), 5, new BigDecimal("100"),
				EntryKind.RECEIVED
			),
			new AddressTransaction("cd02", Instant.parse("2018-09-05T12:00:00Z"), 9, new BigDecimal("-40.25"),
				EntryKind.SENT
			)
		), page);
		assertEquals("offset=50&limit=25", hedgehog.requests().get(0).getRawQuery());
	}

	@Example
	public void shouldReadEveryMintTheSporkHolds() {
		hedgehog.answer("/gridspork/mint-storage", 200, """
			{"type":"MINT_STORAGE","flags":0,"timeStamp":"2026-09-25T09:00:00Z","signatures":[],
			"data":{"mints":{"0x9858EfFD232B4033E47d90003D41EC34EcaEda94/3200000":1500.25,
			"%s/3172700":42}}}""".formatted(ADDRESS)
		);

		assertEquals(Set.of(
			new Mint("0x9858EfFD232B4033E47d90003D41EC34EcaEda94", 3200000, new BigDecimal("1500.25")),
			new Mint(ADDRESS, 3172700, new BigDecimal("42"))
		), Set.copyOf(client.mints()));
	}

	@Example
	public void shouldReadAMintTimedPastWhatAnIntHolds() {
		hedgehog.answer("/gridspork/mint-storage", 200, "{\"data\":{\"mints\":{\"" + ADDRESS + "/4294967295\":1}}}");

		assertEquals(List.of(new Mint(ADDRESS, 4294967295L, BigDecimal.ONE)), client.mints());
	}

	@Example
	public void shouldFindNoMintsWhileNoSporkIsStored() {
		hedgehog.answer("/gridspork/mint-storage", 204, "");

		assertEquals(List.of(), client.mints());
	}

	@Example
	public void shouldRefuseAMintKeptWithoutAHeight() {
		hedgehog.answer("/gridspork/mint-storage", 200, "{\"data\":{\"mints\":{\"" + ADDRESS + "\":1}}}");

		assertThrows(IllegalArgumentException.class, () -> client.mints());
	}

	@Example
	public void shouldSayTheLedgerIsMissingWhileHedgehogHasNone() {
		hedgehog.answer("/bootstrap", 503, "");

		assertThrows(SnapshotMissing.class, () -> client.snapshot());
	}

	@Example
	public void shouldRefuseAnAddressHedgehogCannotDecode() {
		hedgehog.answer(BALANCE_PATH, 400, "");

		assertThrows(IllegalArgumentException.class, () -> client.balance(ADDRESS));
	}

	@Example
	public void shouldReportAnAnswerHedgehogShouldNotGive() {
		hedgehog.answer("/bootstrap", 500, "");

		assertThrows(IllegalStateException.class, () -> client.snapshot());
	}

	@Example
	public void shouldRefuseAnAnswerThatIsNotJson() {
		hedgehog.answer("/bootstrap", 200, "<html><body>Something else lives here</body></html>");

		assertThrows(IllegalStateException.class, () -> client.snapshot());
	}

	@Example
	public void shouldNotFollowARedirectAwayFromTheHedgehogAsked() throws IOException {
		try (StubHedgehog elsewhere = new StubHedgehog()) {
			elsewhere.answer("/bootstrap", 200, SNAPSHOT);
			hedgehog.redirect("/bootstrap", elsewhere.uri().resolve("/bootstrap"));

			assertThrows(IllegalStateException.class, () -> client.snapshot());
			assertTrue(elsewhere.requests().isEmpty(), "the redirect should not have been followed");
		}
	}

	@Example
	public void shouldKeepAnOddAddressInsideItsPathSegment() {
		client.balance("a/b?c");

		assertEquals("/bootstrap/address/a%2Fb%3Fc", hedgehog.requests().get(0).getRawPath());
		assertEquals(null, hedgehog.requests().get(0).getRawQuery());
	}

	private static URI nothingListening() throws IOException {
		try (ServerSocket socket = new ServerSocket(0)) {
			return URI.create("http://127.0.0.1:" + socket.getLocalPort());
		}
	}

	@Example
	public void shouldGiveTheVersionOfTheHedgehogThatAnswers() {
		hedgehog.answer("/version", 202, "{\"version\":\"0.0.8\",\"protocols\":[\"hedgehog/0.0.2\"]}");

		assertEquals(Optional.of("0.0.8"), client.version());
	}

	@Example
	public void shouldGiveNoVersionWhenSomethingElseAnswers() {
		hedgehog.answer("/version", 200, "<html><body>Something else lives here</body></html>");

		assertEquals(Optional.empty(), client.version());
	}

	@Example
	public void shouldGiveNoVersionWhenTheAnswerIsNotHedgehogs() {
		assertEquals(Optional.empty(), client.version());
	}

	@Example
	public void shouldSayHowFarADownloadHasGot() {
		hedgehog.answer("/status", 200, "{\"status\":\"downloading\",\"progress\":42}");

		assertEquals(Optional.of(new HedgehogClient.Status("downloading", 42, null)), client.status());
		assertTrue(client.status().orElseThrow().downloading());
	}

	@Example
	public void shouldSayNothingOfProgressWhileTheSizeOfADownloadIsUnknown() {
		hedgehog.answer("/status", 200, "{\"status\":\"downloading\",\"progress\":null}");

		assertEquals(Optional.of(new HedgehogClient.Status("downloading", null, null)), client.status());
	}

	@Example
	public void shouldSayItIsRunningWhenNothingIsDownloading() {
		hedgehog.answer("/status", 200, "{\"status\":\"running\",\"progress\":100}");

		assertFalse(client.status().orElseThrow().downloading());
	}

	@Example
	public void shouldSayWhyADownloadFailed() {
		hedgehog.answer("/status", 200, "{\"status\":\"failed\",\"progress\":null,\"message\":\"No route\"}");

		assertEquals(Optional.of("No route"), client.status().orElseThrow().failure());
		assertFalse(client.status().orElseThrow().downloading());
	}

	@Example
	public void shouldGiveNoStatusFromAHedgehogThatDoesNotSayIt() {
		assertEquals(Optional.empty(), client.status());
	}

	@Example
	public void shouldListNoPeersWhileHedgehogKnowsNone() {
		hedgehog.answer("/node", 204, "");

		assertEquals(Optional.of(List.of()), client.peers());
	}

	@Example
	public void shouldReadAPeerTheWayHedgehogListsIt() {
		hedgehog.answer("/node", 200, "[" + NODE + "]");

		assertEquals(Optional.of(List.of(new Peer("127.0.0.1:47111", null, 2551150))), client.peers());
	}

	@Example
	public void shouldReadWhetherAPeerIsConnectedWhereHedgehogSays() {
		hedgehog.answer("/node", 200, """
			[{"address":"127.0.0.1:47111","nsPing":0,"connected":false},
			{"address":"127.0.0.1:47112","nsPing":1250000,"connected":true}]""");

		assertEquals(Optional.of(List.of(new Peer("127.0.0.1:47111", false, 0),
			new Peer("127.0.0.1:47112", true, 1250000)
		)), client.peers());
	}

	@Example
	public void shouldListNoPeersFromAnEmptyList() {
		hedgehog.answer("/node", 200, "[]");

		assertEquals(Optional.of(List.of()), client.peers());
	}

	@Example
	public void shouldListNoPeersWhenHedgehogListsNothing() {
		hedgehog.answer("/node", 200, "null");

		assertEquals(Optional.of(List.of()), client.peers());
	}

	@Example
	public void shouldListNoPeerThatIsNothing() {
		hedgehog.answer("/node", 200, "[null]");

		assertEquals(Optional.of(List.of()), client.peers());
	}

	@Example
	public void shouldStillListAPeerBesideOneThatIsNothing() {
		hedgehog.answer("/node", 200, "[null," + NODE + "]");

		assertEquals(Optional.of(List.of(new Peer("127.0.0.1:47111", null, 2551150))), client.peers());
	}

	@Example
	public void shouldGiveNoPeerListWhenHedgehogFails() {
		hedgehog.answer("/node", 500, "");

		assertEquals(Optional.empty(), client.peers());
	}

	@Example
	public void shouldGiveNoPeerListWhenHedgehogAnswersSomethingUnreadable() {
		hedgehog.answer("/node", 200, "[{\"address\":");

		assertEquals(Optional.empty(), client.peers());
	}

	@Example
	public void shouldGiveNoPeerListWhenNothingListens() throws IOException {
		try (HedgehogClient nowhere = new HedgehogClient(nothingListening(), Duration.ofSeconds(2))) {
			assertEquals(Optional.empty(), nowhere.peers());
		}
	}

	@Example
	public void shouldNotReachTheNetworkWithoutPeers() {
		hedgehog.answer("/node", 204, "");

		assertFalse(client.connected());
	}

	@Example
	public void shouldTrustWhatHedgehogSaysOverAnOldPing() {
		hedgehog.answer("/node", 200, peers(peer("false", 1_250_000), peer("false", 0)));

		assertFalse(client.connected());
	}

	@Example
	public void shouldReachTheNetworkThroughOneConnectedPeer() {
		hedgehog.answer("/node", 200, peers(peer("false", 0), peer("true", 1_250_000)));

		assertTrue(client.connected());
	}

	@Example
	public void shouldReachTheNetworkOnceAPeerOfAnOlderHedgehogWasPinged() {
		hedgehog.answer("/node", 200, peers(peer(null, 0), peer(null, 1_250_000)));

		assertTrue(client.connected());
	}

	@Example
	public void shouldNotReachTheNetworkWhileNoPeerOfAnOlderHedgehogWasPinged() {
		hedgehog.answer("/node", 200, peers(peer(null, 0)));

		assertFalse(client.connected());
	}

	@Example
	public void shouldNotReachTheNetworkWhenHedgehogFails() {
		hedgehog.answer("/node", 500, "");

		assertFalse(client.connected());
	}

	@Example
	public void shouldNotReachTheNetworkThroughAnEmptyListOfPeers() {
		hedgehog.answer("/node", 200, "[]");

		assertFalse(client.connected());
	}

	@Example
	public void shouldNotReachTheNetworkWhenHedgehogListsNothing() {
		hedgehog.answer("/node", 200, "null");

		assertFalse(client.connected());
	}

	@Example
	public void shouldNotReachTheNetworkThroughAPeerThatIsNothing() {
		hedgehog.answer("/node", 200, "[null]");

		assertFalse(client.connected());
	}

	@Example
	public void shouldStillReachTheNetworkWhenAPeerBesideItIsNothing() {
		hedgehog.answer("/node", 200, peers("null", peer("true", 1_250_000)));

		assertTrue(client.connected());
	}

	@Example
	public void shouldNotReachTheNetworkWhenHedgehogAnswersSomethingUnreadable() {
		hedgehog.answer("/node", 200, "[{\"connected\":");

		assertFalse(client.connected());
	}

	@Example
	public void shouldNotReachTheNetworkWhenNothingListens() throws IOException {
		try (HedgehogClient nowhere = new HedgehogClient(nothingListening(), Duration.ofSeconds(2))) {
			assertFalse(nowhere.connected());
		}
	}

	private static String peers(final String... peers) {
		return "[" + String.join(",", peers) + "]";
	}

	/* A node as Hedgehog lists it, saying whether it is connected unless that is null, as an older one does. */
	private static String peer(final String connected, final long nsPing) {
		final String flag = connected == null ? "" : ",\"connected\":" + connected;

		return """
			{"address":"seed.unigrid.org:52886","details":{"protocols":["hedgehog/0.0.2"],"version":1},\
			"nsPing":%d,"me":false%s}""".formatted(nsPing, flag);
	}

	@Example
	public void shouldGiveNoVersionWhenNothingListens() throws IOException {
		try (HedgehogClient nowhere = new HedgehogClient(nothingListening(), Duration.ofSeconds(2))) {
			assertEquals(Optional.empty(), nowhere.version());
		}
	}

	@Example
	public void shouldSayHedgehogIsUnavailableWhenNothingListens() throws IOException {
		try (HedgehogClient nowhere = new HedgehogClient(nothingListening(), Duration.ofSeconds(2))) {
			assertThrows(HedgehogUnavailable.class, nowhere::snapshot);
		}
	}

	@Example
	public void shouldGiveUpOnAHedgehogThatNeverAnswers() {
		final long start = System.nanoTime();

		hedgehog.stall("/bootstrap", Duration.ofSeconds(3));

		try (HedgehogClient impatient = new HedgehogClient(hedgehog.uri(), Duration.ofSeconds(1))) {
			assertThrows(HedgehogUnavailable.class, impatient::snapshot);
		}

		assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofMillis(2500)) < 0);
	}

	@Example
	public void shouldTrustTheSelfSignedCertificateOfTheHedgehogHere() throws Exception {
		try (StubHedgehog secure = StubHedgehog.secure();
			HedgehogClient overTls = new HedgehogClient(secure.uri(), Duration.ofSeconds(2))) {

			secure.answer("/version", 202, "{\"version\":\"0.0.8\",\"protocols\":[]}");
			assertEquals(Optional.of("0.0.8"), overTls.version());
		}
	}

	@Example
	public void shouldRefuseAHostOtherThanThisComputer() {
		final IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
			() -> new HedgehogClient(URI.create("https://hedgehog.example.org:52884"), Duration.ofSeconds(2))
		);

		assertTrue(thrown.getMessage().contains("hedgehog.example.org"), thrown.getMessage());
	}

	@Example
	public void shouldAskTheHedgehogOnThisComputerByDefault() {
		assertEquals(URI.create("https://127.0.0.1:52884"), HedgehogClient.LOCAL);
		new HedgehogClient().close();
	}

	@Example
	public void shouldSayHedgehogIsUnavailableWhenItStopsMidAnswer() {
		hedgehog.stallMidAnswer("/bootstrap", Duration.ofSeconds(3));

		try (HedgehogClient impatient = new HedgehogClient(hedgehog.uri(), Duration.ofSeconds(1))) {
			assertThrows(HedgehogUnavailable.class, impatient::snapshot);
		}
	}

	@Example
	public void shouldPresentItsTokenToHedgehogAsBearerCredentials() {
		hedgehog.answer("/version", 202, "{\"version\":\"0.0.8\",\"protocols\":[]}");
		hedgehog.answer("/bootstrap", 200, SNAPSHOT);

		client.version();
		client.snapshot();

		assertEquals(List.of("Bearer " + client.token(), "Bearer " + client.token()), hedgehog.authorizations());
	}

	@Example
	public void shouldUseATokenNoOtherClientHas() {
		try (HedgehogClient other = new HedgehogClient(hedgehog.uri(), Duration.ofSeconds(2))) {
			assertNotEquals(client.token(), other.token());
		}
	}

	@Example
	public void shouldUseATokenTooLongToGuess() {
		assertTrue(client.token().length() >= 32, client.token());
	}

	@Example
	public void shouldAskHedgehogToStop() {
		hedgehog.answer("/stop", 202, "");

		client.stop();

		assertEquals("/stop", hedgehog.requests().get(0).getRawPath());
	}
}

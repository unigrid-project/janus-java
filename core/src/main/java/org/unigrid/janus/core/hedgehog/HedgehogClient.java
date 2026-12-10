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

import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.client.Invocation;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.core.GenericType;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.glassfish.jersey.client.ClientProperties;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** Asks Hedgehog what the frozen legacy ledger holds for the addresses of a wallet. */
public class HedgehogClient implements AutoCloseable {
	public static final URI LOCAL = URI.create("https://127.0.0.1:52884");

	/** The variable of the environment that Hedgehog takes the token it answers to from. */
	public static final String TOKEN_VARIABLE = "HEDGEHOG_REST_TOKEN";

	private static final String LOOPBACK = "127.0.0.1";
	private static final Duration TIMEOUT = Duration.ofSeconds(10);
	private static final int NO_CONTENT = 204;
	private static final int BAD_REQUEST = 400;
	private static final int NOT_FOUND = 404;
	private static final int UNAVAILABLE = 503;
	private static final Set<Integer> NODE_TAKEN = Set.of(200, 201, 304, 409);
	private static final int TOKEN_BYTES = 32;
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final GenericType<List<AddressTransaction>> TRANSACTIONS = new GenericType<>() {
	};
	private static final GenericType<List<Peer>> PEERS = new GenericType<>() {
	};

	/** The part of Hedgehog's version answer Janus reads. */
	public record Version(String version) {
	}

	/**
	 * What Hedgehog is busy with: downloading, with the percentage done once it is known, running, or running
	 * after a download that failed, which its message says why.
	 */
	public record Status(String status, Integer progress, String message) {
		public boolean downloading() {
			return "downloading".equals(status);
		}

		/** Why the last download failed, when Hedgehog says it did. */
		public Optional<String> failure() {
			return "failed".equals(status) ? Optional.ofNullable(message) : Optional.empty();
		}
	}

	/** The part of the mint storage spork Janus reads: every mint, keyed by its address and number. */
	public record MintStorage(MintData data) {
	}

	public record MintData(Map<String, BigDecimal> mints) {
	}

	/**
	 * The part of a node in Hedgehog's peer list Janus reads: where it is, as host and port. A newer Hedgehog
	 * says whether the node is connected; an older one only gives the nanoseconds its last ping took, kept even
	 * after the node drops, and 0 before the first ping.
	 */
	public record Peer(String address, Boolean connected, long nsPing) {
	}

	private final String token;
	private final Client client;
	private final WebTarget hedgehog;

	public HedgehogClient() {
		this(LOCAL);
	}

	/** A client for the Hedgehog at this address, which has to be on this computer. */
	public HedgehogClient(final URI base) {
		this(base, TIMEOUT);
	}

	/**
	 * A client for the Hedgehog at this address that asks with the token this environment holds, where Hedgehog
	 * takes its own from too, so that whoever started Janus with one can ask the Hedgehog it starts. Without one the
	 * client has a token of its own.
	 */
	public static HedgehogClient of(final URI base, final Map<String, String> environment) {
		final String given = environment.get(TOKEN_VARIABLE);

		return new HedgehogClient(base, TIMEOUT, given == null || given.isBlank() ? newToken() : given);
	}

	HedgehogClient(final URI base, final Duration timeout) {
		this(base, timeout, newToken());
	}

	private HedgehogClient(final URI base, final Duration timeout, final String token) {
		if (!LOOPBACK.equals(base.getHost())) {
			throw new IllegalArgumentException("Hedgehog is only ever asked on this computer, never at " + base);
		}

		this.token = token;
		client = ClientBuilder.newBuilder().sslContext(trustingContext())
			.hostnameVerifier((host, _) -> LOOPBACK.equals(host))
			.property(ClientProperties.FOLLOW_REDIRECTS, false)
			.register(bearerToken())
			.connectTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS)
			.readTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS).build();
		hedgehog = client.target(base);
	}

	/** The token Hedgehog has to be started with for it to answer this client. */
	String token() {
		return token;
	}

	public SnapshotInfo snapshot() {
		return ask(hedgehog.path("bootstrap"),
			response -> read(response, answer -> answer.readEntity(SnapshotInfo.class))
		);
	}

	public Optional<AddressBalance> balance(final String address) {
		return ask(address(address), response -> response.getStatus() == NOT_FOUND ? Optional.empty()
			: Optional.of(read(response, answer -> answer.readEntity(AddressBalance.class)))
		);
	}

	public List<AddressTransaction> transactions(final String address, final int offset, final int limit) {
		final WebTarget page = address(address).path("transactions").queryParam("offset", offset)
			.queryParam("limit", limit);

		return ask(page, response -> read(response, answer -> answer.readEntity(TRANSACTIONS)));
	}

	/** Every mint the foundation's mint storage spork holds, or none while no such spork is stored. */
	public List<Mint> mints() {
		final Optional<MintStorage> spork = ask(hedgehog.path("gridspork/mint-storage"),
			response -> response.getStatus() == NO_CONTENT ? Optional.empty()
				: Optional.of(read(response, answer -> answer.readEntity(MintStorage.class)))
		);

		return spork.map(MintStorage::data).map(MintData::mints).orElse(Map.of()).entrySet().stream()
			.map(mint -> Mint.of(mint.getKey(), mint.getValue())).toList();
	}

	/**
	 * The version of the Hedgehog answering here, or empty when none does. Something else answering on
	 * Hedgehog's port counts as no Hedgehog, since it cannot be asked about the ledger either.
	 */
	public Optional<String> version() {
		try {
			return Optional.ofNullable(ask(hedgehog.path("version"),
				response -> read(response, answer -> answer.readEntity(Version.class))
			)).map(Version::version);
		} catch (HedgehogUnavailable | SnapshotMissing | IllegalArgumentException | IllegalStateException e) {
			return Optional.empty();
		}
	}

	/** What Hedgehog is busy with, or empty when it does not say, as an older Hedgehog does not. */
	public Optional<Status> status() {
		try {
			return Optional.of(ask(hedgehog.path("status"),
				response -> read(response, answer -> answer.readEntity(Status.class))
			));
		} catch (HedgehogUnavailable | SnapshotMissing | IllegalArgumentException | IllegalStateException e) {
			return Optional.empty();
		}
	}

	/**
	 * The nodes Hedgehog knows of, or empty when it does not answer. A list given as null counts as no nodes,
	 * and a node given as null is passed over.
	 */
	public Optional<List<Peer>> peers() {
		try {
			final List<Peer> listed = ask(hedgehog.path("node"), response -> response.getStatus() == NO_CONTENT
				? List.<Peer>of() : read(response, answer -> answer.readEntity(PEERS))
			);

			return Optional.of(listed == null ? List.of() : listed.stream().filter(Objects::nonNull).toList());
		} catch (HedgehogUnavailable | SnapshotMissing | IllegalArgumentException | IllegalStateException e) {
			return Optional.empty();
		}
	}

	/**
	 * Gives Hedgehog a node to connect to, as host and port. Hedgehog has the node once it says it added it, that a
	 * peer already told it of the node, that the node is Hedgehog itself, or that it was given the node before.
	 */
	public void addNode(final String address) {
		final int status = ask(hedgehog.path("node"), request -> request.post(Entity.text(address)),
			Response::getStatus
		);

		if (!NODE_TAKEN.contains(status)) {
			throw new IllegalStateException("Hedgehog did not take the node " + address + "; it answered "
				+ status
			);
		}
	}

	public void stop() {
		ask(hedgehog.path("stop"), request -> request.post(Entity.json("")),
			response -> read(response, answer -> answer.getStatus())
		);
	}

	@Override
	public void close() {
		client.close();
	}

	/* The address is a template value, so a slash or a question mark in it stays inside its own segment. */
	private WebTarget address(final String address) {
		return hedgehog.path("bootstrap/address/{address}").resolveTemplate("address", address);
	}

	private ClientRequestFilter bearerToken() {
		return request -> request.getHeaders().add(HttpHeaders.AUTHORIZATION, "Bearer " + token);
	}

	private static String newToken() {
		final byte[] bytes = new byte[TOKEN_BYTES];

		RANDOM.nextBytes(bytes);
		return HexFormat.of().formatHex(bytes);
	}

	private static <T> T ask(final WebTarget target, final Function<Response, T> reader) {
		return ask(target, request -> request.get(), reader);
	}

	private static <T> T ask(final WebTarget target, final Function<Invocation.Builder, Response> call,
		final Function<Response, T> reader) {

		try (Response response = call.apply(target.request(MediaType.APPLICATION_JSON_TYPE))) {
			return reader.apply(response);
		} catch (ProcessingException e) {
			throw new HedgehogUnavailable("Hedgehog does not answer at " + target.getUri(), e);
		}
	}

	private static <T> T read(final Response response, final Function<Response, T> entity) {
		final int status = response.getStatus();

		if (status == UNAVAILABLE) {
			throw new SnapshotMissing("Hedgehog holds no legacy ledger yet");
		}

		if (status == BAD_REQUEST) {
			throw new IllegalArgumentException("Hedgehog does not take that for a legacy address");
		}

		if (response.getStatusInfo().getFamily() != Response.Status.Family.SUCCESSFUL) {
			throw new IllegalStateException("Hedgehog answered " + status);
		}

		try {
			return entity.apply(response);
		} catch (ProcessingException e) {
			if (cutOff(e)) {
				throw new HedgehogUnavailable("Hedgehog stopped answering halfway", e);
			}

			throw new IllegalStateException("Hedgehog answered with something Janus cannot read", e);
		}
	}

	/* A read that times out or breaks halfway surfaces several layers down, wrapped by the JSON reader. */
	private static boolean cutOff(final Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof IOException) {
				return true;
			}
		}

		return false;
	}

	/*
	 * Hedgehog makes a new self-signed certificate every time it starts, so there is no certificate to
	 * pin. What is trusted instead is the address: the client talks to this computer and nowhere else,
	 * never following a redirect away from it, and all it asks for is public ledger data whose signature
	 * Hedgehog has already checked.
	 */
	private static SSLContext trustingContext() {
		final X509TrustManager anyCertificate = new X509TrustManager() {
			@Override
			public void checkClientTrusted(final X509Certificate[] chain, final String authType) {
			}

			@Override
			public void checkServerTrusted(final X509Certificate[] chain, final String authType) {
			}

			@Override
			public X509Certificate[] getAcceptedIssuers() {
				return new X509Certificate[0];
			}
		};

		try {
			final SSLContext context = SSLContext.getInstance("TLS");

			context.init(null, new TrustManager[] {anyCertificate}, null);
			return context;
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("This Java platform offers no TLS", e);
		}
	}
}

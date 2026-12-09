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

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/** A stand-in for Hedgehog's REST server that answers each path the way a test tells it to. */
class StubHedgehog implements AutoCloseable {
	private static final String THROWAWAY = "throwaway";
	private static final Answer NOT_FOUND = new Answer(404, "", Duration.ZERO, Map.of(), false);

	private record Answer(int status, String body, Duration delay, Map<String, String> headers, boolean cutShort) {
	}

	private final HttpServer server;
	private final String scheme;
	private final Map<String, Answer> answers = new ConcurrentHashMap<>();
	private final List<URI> requests = new CopyOnWriteArrayList<>();
	private final List<String> authorizations = new CopyOnWriteArrayList<>();
	private final List<String> methods = new CopyOnWriteArrayList<>();
	private final List<String> bodies = new CopyOnWriteArrayList<>();
	private final List<String> contentTypes = new CopyOnWriteArrayList<>();
	private final AtomicInteger atOnce = new AtomicInteger();
	private final AtomicInteger mostAtOnce = new AtomicInteger();
	private final ExecutorService handlers = Executors.newCachedThreadPool(
		Thread.ofPlatform().name("stub-hedgehog-", 1).daemon().factory()
	);
	private volatile Duration slowdown = Duration.ZERO;

	StubHedgehog() throws IOException {
		this(HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0), "http");
	}

	StubHedgehog(final HttpServer server, final String scheme) {
		this.server = server;
		this.scheme = scheme;
		server.createContext("/", this::handle);
		server.setExecutor(handlers);
		server.start();
	}

	/** A stand-in behind a self-signed certificate made for it alone, the way Hedgehog makes one each start. */
	static StubHedgehog secure() throws IOException, GeneralSecurityException, InterruptedException {
		return new StubHedgehog(httpsServer(0), "https");
	}

	/** The server behind such a certificate, not yet answering anything. */
	static HttpsServer httpsServer(final int port) throws IOException, GeneralSecurityException, InterruptedException {
		final Path store = Files.createTempFile("hedgehog", ".p12");

		Files.delete(store);

		final String keytoolPath = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
		final Process keytool = new ProcessBuilder(keytoolPath,
			"-genkeypair", "-alias", "hedgehog", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=localhost",
			"-validity", "1", "-storetype", "PKCS12", "-keystore", store.toString(), "-storepass", THROWAWAY,
			"-keypass", THROWAWAY
		).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();

		if (keytool.waitFor() != 0) {
			throw new IllegalStateException("keytool could not make a certificate");
		}

		final KeyStore keys = KeyStore.getInstance("PKCS12");

		try (InputStream in = Files.newInputStream(store)) {
			keys.load(in, THROWAWAY.toCharArray());
		} finally {
			Files.delete(store);
		}

		final KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
		final SSLContext context = SSLContext.getInstance("TLS");
		final InetSocketAddress address = new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
		final HttpsServer server = HttpsServer.create(address, 0);

		factory.init(keys, THROWAWAY.toCharArray());
		context.init(factory.getKeyManagers(), null, null);
		server.setHttpsConfigurator(new HttpsConfigurator(context));
		return server;
	}

	void answer(final String rawPath, final int status, final String body) {
		answers.put(rawPath, new Answer(status, body, Duration.ZERO, Map.of(), false));
	}

	void stall(final String rawPath, final Duration delay) {
		answers.put(rawPath, new Answer(200, "{}", delay, Map.of(), false));
	}

	void redirect(final String rawPath, final URI location) {
		answers.put(rawPath, new Answer(302, "", Duration.ZERO, Map.of("Location", location.toString()),
			false
		));
	}

	/* Sends the start of an answer and then goes quiet, the way a Hedgehog that hangs mid-answer would. */
	void stallMidAnswer(final String rawPath, final Duration delay) {
		stallMidAnswer(rawPath, "{\"tipHash\":", delay);
	}

	void stallMidAnswer(final String rawPath, final String start, final Duration delay) {
		answers.put(rawPath, new Answer(200, start, delay, Map.of(), true));
	}

	List<URI> requests() {
		return requests;
	}

	/** The Authorization header of each request, in the order they came; null where a request had none. */
	List<String> authorizations() {
		return authorizations;
	}

	/** The HTTP method of each request, in the order they came. */
	List<String> methods() {
		return methods;
	}

	/** The body of each request, in the order they came; empty where a request had none. */
	List<String> bodies() {
		return bodies;
	}

	/** The Content-Type header of each request, in the order they came; null where a request had none. */
	List<String> contentTypes() {
		return contentTypes;
	}

	URI uri() {
		return URI.create(scheme + "://127.0.0.1:" + server.getAddress().getPort());
	}

	/** Makes every answer wait this long, so that requests asked for at once can be seen to overlap. */
	void slowdown(final Duration delay) {
		slowdown = delay;
	}

	/** The most requests that were being answered at the same moment. */
	int mostAtOnce() {
		return mostAtOnce.get();
	}

	/*
	 * A request counts while it waits to be answered and stops counting before the answer goes out, as the asker
	 * is free to send the next one the moment it has the answer, and one that is still being written out would
	 * count beside it.
	 */
	private void handle(final HttpExchange exchange) throws IOException {
		mostAtOnce.accumulateAndGet(atOnce.incrementAndGet(), Math::max);

		try {
			pause(slowdown);
		} finally {
			atOnce.decrementAndGet();
		}

		answer(exchange);
	}

	private void answer(final HttpExchange exchange) throws IOException {
		requests.add(exchange.getRequestURI());
		methods.add(exchange.getRequestMethod());
		authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
		contentTypes.add(exchange.getRequestHeaders().getFirst("Content-Type"));
		bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));

		final URI asked = exchange.getRequestURI();
		final Answer answer = answers.getOrDefault(asked.getRawPath() + "?" + asked.getRawQuery(),
			answers.getOrDefault(asked.getRawPath(), NOT_FOUND)
		);
		final byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);

		if (!answer.cutShort()) {
			pause(answer.delay());
		}

		exchange.getResponseHeaders().set("Content-Type", "application/json");
		answer.headers().forEach(exchange.getResponseHeaders()::set);
		exchange.sendResponseHeaders(answer.status(), answer.cutShort() || body.length == 0 ? 0 : body.length);

		try (OutputStream out = exchange.getResponseBody()) {
			out.write(body);
			out.flush();

			if (answer.cutShort()) {
				pause(answer.delay());
			}
		}
	}

	private static void pause(final Duration delay) {
		try {
			Thread.sleep(delay.toMillis());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	@Override
	public void close() {
		server.stop(0);
		handlers.shutdownNow();
	}
}

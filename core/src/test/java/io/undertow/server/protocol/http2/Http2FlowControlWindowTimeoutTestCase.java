/*
 * JBoss, Home of Professional Open Source.
 * Copyright 2014-2026 Red Hat, Inc., and individual contributors
 * as indicated by the @author tags.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */

package io.undertow.server.protocol.http2;

import io.undertow.Undertow;
import io.undertow.UndertowOptions;
import io.undertow.client.ClientCallback;
import io.undertow.client.ClientConnection;
import io.undertow.client.ClientExchange;
import io.undertow.client.ClientRequest;
import io.undertow.client.UndertowClient;
import io.undertow.protocols.ssl.UndertowXnioSsl;
import io.undertow.server.DefaultByteBufferPool;
import io.undertow.server.handlers.BlockingHandler;
import io.undertow.testutils.DefaultServer;
import io.undertow.testutils.HttpOneOnly;
import io.undertow.util.Headers;
import io.undertow.util.Methods;
import io.undertow.util.Protocols;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.xnio.IoUtils;
import org.xnio.OptionMap;
import org.xnio.Options;
import org.xnio.Xnio;
import org.xnio.XnioWorker;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * A blocking HTTP/2 response write must not wait forever when the peer never sends WINDOW_UPDATE.
 * Run it with io.undertow.await_writable_timeout set low for the test JVM (-Dsurefire.jpda.args=...): the
 * property is read once, when the framed sink channel class loads, and defaults to ten minutes.
 */
@RunWith(DefaultServer.class)
@HttpOneOnly
public class Http2FlowControlWindowTimeoutTestCase {

    @Test
    public void blockingWriteFailsWhenPeerNeverUpdatesTheWindow() throws Exception {
        int port = DefaultServer.getHostPort("default") + 1;
        final CompletableFuture<String> writeOutcome = new CompletableFuture<>();

        Undertow server = Undertow.builder()
                .addHttpsListener(port, DefaultServer.getHostAddress("default"), DefaultServer.getServerSslContext())
                .setServerOption(UndertowOptions.ENABLE_HTTP2, true)
                .setSocketOption(Options.REUSE_ADDRESSES, true)
                .setHandler(new BlockingHandler(exchange -> {
                    if (!exchange.getProtocol().equals(Protocols.HTTP_2_0)) {
                        writeOutcome.complete("not HTTP/2: " + exchange.getProtocol());
                        return;
                    }
                    // far more than the peer's initial 65535 byte flow control window
                    byte[] chunk = new byte[16 * 1024];
                    try {
                        OutputStream out = exchange.getOutputStream();
                        for (int i = 0; i < 64; i++) {
                            out.write(chunk);
                        }
                        out.flush();
                        writeOutcome.complete("write completed although the peer never updated the window");
                    } catch (IOException expected) {
                        writeOutcome.complete("write failed");
                    }
                }))
                .build();
        server.start();

        XnioWorker clientWorker = Xnio.getInstance().createWorker(null, OptionMap.builder()
                .set(Options.WORKER_IO_THREADS, 2)
                .set(Options.TCP_NODELAY, true)
                .set(Options.WORKER_NAME, "Client")
                .getMap());
        ClientConnection connection = null;
        try {
            URI address = new URI("https://" + DefaultServer.getHostAddress() + ":" + port);
            connection = UndertowClient.getInstance().connect(address, clientWorker,
                    new UndertowXnioSsl(clientWorker.getXnio(), OptionMap.EMPTY, DefaultServer.getClientSSLContext()),
                    // the body this client never reads stays in its buffers when the connection is torn down, so they come
                    // from a pool of their own and not from the pool DefaultServer checks for leaks
                    new DefaultByteBufferPool(true, 8192), OptionMap.create(UndertowOptions.ENABLE_HTTP2, true)).get();
            final ClientConnection conn = connection;
            // the client never reads the response body, so it never sends WINDOW_UPDATE
            conn.getIoThread().execute(() -> {
                ClientRequest request = new ClientRequest().setMethod(Methods.GET).setPath("/");
                request.getRequestHeaders().put(Headers.HOST, DefaultServer.getHostAddress());
                conn.sendRequest(request, new ClientCallback<ClientExchange>() {
                    @Override
                    public void completed(ClientExchange result) {
                    }

                    @Override
                    public void failed(IOException e) {
                        writeOutcome.completeExceptionally(e);
                    }
                });
            });

            Assert.assertEquals("write failed", writeOutcome.get(30, TimeUnit.SECONDS));
        } finally {
            IoUtils.safeClose(connection);
            clientWorker.shutdownNow();
            server.stop();
        }
    }
}

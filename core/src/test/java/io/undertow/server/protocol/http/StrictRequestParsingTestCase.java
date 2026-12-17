/*
 * JBoss, Home of Professional Open Source.
 * Copyright 2026 Red Hat, Inc., and individual contributors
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

package io.undertow.server.protocol.http;

import io.undertow.Undertow;
import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Sends raw requests to a listener and checks that malformed request and header lines
 * are refused, see CVE-2026-28367, CVE-2026-28368 and CVE-2026-28369.
 */
public class StrictRequestParsingTestCase {

    private static Undertow server;
    private static InetAddress address;
    private static int port;

    @BeforeClass
    public static void startServer() {
        address = InetAddress.getLoopbackAddress();
        server = Undertow.builder()
                .addHttpListener(0, address.getHostAddress())
                .setHandler(new HttpHandler() {
                    @Override
                    public void handleRequest(HttpServerExchange exchange) {
                        exchange.getResponseSender().send("ok");
                    }
                })
                .build();
        server.start();
        port = ((InetSocketAddress) server.getListenerInfo().get(0).getAddress()).getPort();
    }

    @AfterClass
    public static void stopServer() {
        if (server != null) {
            server.stop();
        }
    }

    @Test
    public void testWellFormedRequestIsAccepted() throws IOException {
        Assert.assertEquals("HTTP/1.1 200 OK", statusLine("GET / HTTP/1.1\r\nHost: localhost\r\nX-Test: value\r\n\r\n"));
    }

    @Test
    public void testBareCarriageReturnAfterRequestLineIsRejected() throws IOException {
        Assert.assertEquals("HTTP/1.1 400 Bad Request", statusLine("GET / HTTP/1.1\rHost: localhost\r\n\r\n"));
    }

    @Test
    public void testBareCarriageReturnAfterHeaderLineIsRejected() throws IOException {
        Assert.assertEquals("HTTP/1.1 400 Bad Request", statusLine("GET / HTTP/1.1\r\nHost: localhost\rX-Test: value\r\n\r\n"));
    }

    @Test
    public void testSpaceInHeaderNameIsRejected() throws IOException {
        Assert.assertEquals("HTTP/1.1 400 Bad Request", statusLine("GET / HTTP/1.1\r\nHost: localhost\r\nX Test: value\r\n\r\n"));
    }

    @Test
    public void testWhitespaceBeforeFirstHeaderNameIsRejected() throws IOException {
        Assert.assertEquals("HTTP/1.1 400 Bad Request", statusLine("GET / HTTP/1.1\r\n Host: localhost\r\n\r\n"));
    }

    private static String statusLine(String request) throws IOException {
        try (Socket socket = new Socket(address, port)) {
            socket.setSoTimeout(10000);
            OutputStream out = socket.getOutputStream();
            out.write(request.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
            return in.readLine();
        }
    }
}

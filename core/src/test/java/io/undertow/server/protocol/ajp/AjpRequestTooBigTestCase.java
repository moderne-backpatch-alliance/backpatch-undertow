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

package io.undertow.server.protocol.ajp;

import io.undertow.Undertow;
import io.undertow.UndertowOptions;
import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;
import io.undertow.server.RequestTooBigException;
import io.undertow.server.handlers.BlockingHandler;
import io.undertow.testutils.DefaultServer;
import io.undertow.testutils.ProxyIgnore;
import io.undertow.util.StatusCodes;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

@RunWith(DefaultServer.class)
@ProxyIgnore
public class AjpRequestTooBigTestCase {

    private static final int PORT = DefaultServer.getHostPort() + 11;
    private static final int MAX_ENTITY_SIZE = 10;
    private static final int BODY_SIZE = 100;

    private static Undertow undertow;

    @BeforeClass
    public static void setup() {
        undertow = Undertow.builder()
                .setServerOption(UndertowOptions.MAX_ENTITY_SIZE, (long) MAX_ENTITY_SIZE)
                .addListener(
                        new Undertow.ListenerBuilder()
                                .setType(Undertow.ListenerType.AJP)
                                .setHost(DefaultServer.getHostAddress())
                                .setPort(PORT)
                ).setHandler(new BlockingHandler(new HttpHandler() {
                    @Override
                    public void handleRequest(HttpServerExchange exchange) throws Exception {
                        InputStream in = exchange.getInputStream();
                        try {
                            byte[] buf = new byte[1024];
                            while (in.read(buf) != -1) {
                            }
                        } catch (RequestTooBigException e) {
                            exchange.setStatusCode(StatusCodes.REQUEST_ENTITY_TOO_LARGE);
                        }
                    }
                }))
                .build();
        undertow.start();
    }

    @AfterClass
    public static void after() {
        undertow.stop();
    }

    @Test
    public void requestBodyOverMaxEntitySizeGetsAResponse() throws IOException {
        try (Socket socket = new Socket(DefaultServer.getHostAddress(), PORT)) {
            socket.setSoTimeout(10000);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.write(forwardRequest());
            out.write(bodyChunk(new byte[BODY_SIZE]));
            out.flush();

            DataInputStream in = new DataInputStream(socket.getInputStream());
            int a;
            try {
                a = in.read();
            } catch (IOException e) {
                a = -1;
            }
            Assert.assertNotEquals("connection was closed without a response", -1, a);
            Assert.assertEquals('A', a);
            Assert.assertEquals('B', in.read());
            in.readUnsignedShort();
            Assert.assertEquals("expected SEND_HEADERS", 4, in.read());
            Assert.assertEquals(StatusCodes.REQUEST_ENTITY_TOO_LARGE, in.readUnsignedShort());
        }
    }

    private static byte[] forwardRequest() throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        DataOutputStream p = new DataOutputStream(payload);
        p.writeByte(2); // FORWARD_REQUEST
        p.writeByte(4); // POST
        writeString(p, "HTTP/1.1");
        writeString(p, "/");
        writeString(p, "127.0.0.1");
        writeString(p, "localhost");
        writeString(p, "localhost");
        p.writeShort(80);
        p.writeBoolean(false);
        p.writeShort(2);
        p.writeShort(0xA008); // Content-Length
        writeString(p, Integer.toString(BODY_SIZE));
        p.writeShort(0xA00B); // Host
        writeString(p, "localhost");
        p.writeByte(0xFF);
        return packet(payload.toByteArray());
    }

    private static byte[] bodyChunk(byte[] data) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        DataOutputStream p = new DataOutputStream(payload);
        p.writeShort(data.length);
        p.write(data);
        return packet(payload.toByteArray());
    }

    private static byte[] packet(byte[] payload) throws IOException {
        ByteArrayOutputStream packet = new ByteArrayOutputStream();
        DataOutputStream p = new DataOutputStream(packet);
        p.writeByte(0x12);
        p.writeByte(0x34);
        p.writeShort(payload.length);
        p.write(payload);
        return packet.toByteArray();
    }

    private static void writeString(DataOutputStream out, String s) throws IOException {
        byte[] bytes = s.getBytes(StandardCharsets.US_ASCII);
        out.writeShort(bytes.length);
        out.write(bytes);
        out.writeByte(0);
    }
}

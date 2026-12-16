/*
 * JBoss, Home of Professional Open Source.
 * Copyright 2014 Red Hat, Inc., and individual contributors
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

package io.undertow.server.handlers;

import io.undertow.testutils.DefaultServer;
import io.undertow.testutils.HttpClientUtils;
import io.undertow.testutils.TestHttpClient;
import io.undertow.util.Headers;
import io.undertow.util.StatusCodes;
import org.apache.http.HttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.util.Collection;
import java.util.Map;

/**
 * The resources learned for one referer stay within the handler's entry limit.
 */
@RunWith(DefaultServer.class)
public class LearningPushHandlerTestCase {

    private static final int MAX_ENTRIES = 5;
    private static final int REQUESTS = 30;

    @Test
    public void learnedResourcesPerRefererStayWithinMaxEntries() throws Exception {
        LearningPushHandler handler = new LearningPushHandler(MAX_ENTRIES, -1, ResponseCodeHandler.HANDLE_200);
        DefaultServer.setRootHandler(handler);
        String referer = DefaultServer.getDefaultServerURL() + "/page";
        TestHttpClient client = new TestHttpClient();
        try {
            for (int i = 0; i < REQUESTS; i++) {
                HttpGet get = new HttpGet(DefaultServer.getDefaultServerURL() + "/resource" + i);
                get.addHeader(Headers.REFERER_STRING, referer);
                HttpResponse result = client.execute(get);
                Assert.assertEquals(StatusCodes.OK, result.getStatusLine().getStatusCode());
                HttpClientUtils.readResponse(result);
            }
        } finally {
            client.getConnectionManager().shutdown();
        }
        Collection<?> learned = awaitLearned(handler, referer, "/resource" + (REQUESTS - 1));
        Assert.assertTrue("learned " + learned.size() + " resources for one referer", learned.size() <= MAX_ENTRIES);
    }

    // Learning runs in an exchange completion listener, possibly after the client read the response.
    // Reflection keeps the test compiling against the unbounded maps the fix replaces.
    private static Collection<?> awaitLearned(LearningPushHandler handler, String referer, String lastPath) throws Exception {
        Field cacheField = LearningPushHandler.class.getDeclaredField("cache");
        cacheField.setAccessible(true);
        Object cache = cacheField.get(handler);
        long deadline = System.currentTimeMillis() + 10000;
        while (true) {
            Object pushes = cache.getClass().getMethod("get", Object.class).invoke(cache, referer);
            if (pushes != null) {
                Collection<?> keys = pushes instanceof Map ? ((Map<?, ?>) pushes).keySet()
                        : (Collection<?>) pushes.getClass().getMethod("keySet").invoke(pushes);
                for (Object key : keys) {
                    if (key.toString().endsWith(lastPath)) {
                        return keys;
                    }
                }
            }
            if (System.currentTimeMillis() > deadline) {
                Assert.fail("the last resource was never learned for " + referer);
            }
            Thread.sleep(20);
        }
    }
}

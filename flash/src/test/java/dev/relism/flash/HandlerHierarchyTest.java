package dev.relism.flash;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.relism.flash.http.ContentType;
import dev.relism.flash.http.Duplex;
import dev.relism.flash.http.DuplexHandler;
import dev.relism.flash.http.Exchange;
import dev.relism.flash.http.Request;
import dev.relism.flash.http.RequestHandler;
import dev.relism.flash.http.Response;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class HandlerHierarchyTest {

    @Test
    void initializationRunsOnceAndCannotRebindAHandlerToAnotherApp() {
        Services first = new Services();
        ProbeRequest handler = new ProbeRequest();

        handler.initialize(first);
        handler.initialize(first);

        assertEquals(1, handler.initialized);
        assertSame(first, handler.services);
        assertThrows(IllegalStateException.class, () -> handler.initialize(new Services()));
    }

    @Test
    void requestHandlersTurnTheirReturnValueIntoTheExchangeAnswer() throws Exception {
        Response response = new Response(200, ContentType.TEXT_PLAIN);
        Exchange exchange = new Exchange().reset(null, response, null);

        RequestHandler.of((request, current) -> "answer").serve(exchange);

        assertSame(response, exchange.response());
        assertArrayEquals("answer".getBytes(StandardCharsets.UTF_8), response.getBody());

        Response replacement = new Response(201, ContentType.NONE);
        RequestHandler.of((request, current) -> replacement)
                .serve(exchange.reset(null, response, null));
        assertSame(replacement, exchange.response());
    }

    @Test
    void servingPreparesTheHandshakeThenRunsTheProtocolOnTheBoundTransport() throws Exception {
        MemoryDuplex transport = new MemoryDuplex();
        ProbeDuplex handler = new ProbeDuplex();
        Response response = new Response(200, ContentType.NONE);
        Exchange exchange = new Exchange().reset(null, response, transport);

        handler.serve(exchange);

        assertEquals("prepare,handle", String.join(",", handler.steps));
        assertSame(response, transport.boundResponse());
        assertTrue(transport.protocolSwitched());
        assertEquals("handled", transport.output.toString(StandardCharsets.UTF_8));
    }

    @Test
    void recoveryAnswersTheFailureWithoutRunningTheProtocolAgain() throws Exception {
        MemoryDuplex transport = new MemoryDuplex();
        Response response = new Response(200, ContentType.TEXT_PLAIN);
        Exchange exchange = new Exchange().reset(null, response, transport);
        ProbeDuplex refusing = new ProbeDuplex() {
            @Override protected void handle(Request request, Response response, Duplex duplex) {
                steps.add("handle");
                throw new IllegalStateException("refused before writing");
            }
        };

        assertThrows(IllegalStateException.class, () -> refusing.serve(exchange));
        exchange.recover("fallback");

        assertEquals("prepare,handle", String.join(",", refusing.steps));
        assertArrayEquals("fallback".getBytes(StandardCharsets.UTF_8), response.getBody());
    }

    @Test
    void aDuplexHandlerDoesNotSwitchTheHttp1ConnectionByDefault() throws Exception {
        MemoryDuplex transport = new MemoryDuplex();
        Exchange exchange = new Exchange().reset(null, new Response(200, ContentType.NONE), transport);

        new DefaultDuplex().serve(exchange);

        assertFalse(transport.protocolSwitched());
    }

    private static final class ProbeRequest extends RequestHandler {
        int initialized;
        Services services;

        @Override protected void onInit() {
            initialized++;
            services = services();
        }

        @Override protected Object handle(Request request, Response response) {
            return null;
        }
    }

    private static class ProbeDuplex extends DuplexHandler {
        final List<String> steps = new ArrayList<>();

        @Override protected void prepare(Request request, Response response) {
            steps.add("prepare");
        }

        @Override protected boolean switchesProtocol(Request request) {
            return true;
        }

        @Override protected void handle(Request request, Response response, Duplex duplex) throws Exception {
            steps.add("handle");
            duplex.write("handled".getBytes(StandardCharsets.UTF_8));
        }
    }

    private static final class DefaultDuplex extends DuplexHandler {
        @Override protected void handle(Request request, Response response, Duplex duplex) {}
    }

    private static final class MemoryDuplex extends Duplex {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();

        @Override public void write(byte[] bytes, int offset, int length) {
            output.write(bytes, offset, length);
        }

        @Override public void flush() {}
        @Override public int fill() { return -1; }
        @Override public byte[] array() { return new byte[0]; }
        @Override public int offset() { return 0; }
        @Override public void advance(int count) {}

        Response boundResponse() { return response(); }
        boolean protocolSwitched() { return switchesProtocol(); }
    }
}

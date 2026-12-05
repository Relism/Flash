package dev.relism.flash.http;

import dev.relism.flash.routing.Next;
import dev.relism.flash.routing.Router;

import java.util.ArrayList;

/**
 * One request, its mutable response plan and the transport that executes it. Reused by a
 * connection.
 *
 * <p>A handler prepares this object, then {@link Handler#serve} runs what it left: a streaming
 * body or a duplex protocol. Both happen at the end of the middleware chain, so every middleware
 * encloses the whole exchange: when its {@code next} returns, the exchange is over.
 */
public final class Exchange {
    private Request request;
    private Response response;
    private Duplex transport;
    private DuplexHandler duplex;
    private boolean switchProtocol;
    private boolean executed;
    private ArrayList<Router.Scratch> embeddedScratch;
    private int embeddedDepth;

    public Exchange reset(Request request, Response response, Duplex transport) {
        this.request = request;
        this.response = response;
        this.transport = transport;
        clear();
        return this;
    }

    /** Dispatches an embedded app using matching state owned by this connection or stream. */
    public void dispatchEmbedded(Router router) throws Exception {
        if (embeddedScratch == null) embeddedScratch = new ArrayList<>(1);
        if (embeddedDepth == embeddedScratch.size()) embeddedScratch.add(router.newScratch());
        Router.Scratch scratch = embeddedScratch.get(embeddedDepth++);
        try {
            router.dispatch(this, scratch);
        } finally {
            scratch.clearMatch();
            embeddedDepth--;
        }
    }

    public Request request() {
        return request;
    }

    public Response response() {
        return response;
    }

    public void answer(Object value) {
        response = value instanceof Response answer ? answer : value == null ? response : response.setBody(value);
    }

    /**
     * Runs {@code chain}, then what it left to stream: the body of a middleware that answered
     * without calling {@code next}. An {@link AnsweredFailure} goes on to the app around an embedded
     * one, so its middleware sees the work fail too, and ends here for the outermost app.
     */
    public void run(Next chain) throws Exception {
        try {
            chain.handle(this);
            execute();
        } catch (AnsweredFailure answered) {
            if (embeddedDepth > 0) throw answered;
        }
    }

    /** Replaces whatever was prepared with {@code value}, and runs it if it streams: how a failure is answered. */
    public void recover(Object value) throws Exception {
        clear();
        answer(value);
        execute();
    }

    private void clear() {
        duplex = null;
        switchProtocol = false;
        executed = false;
    }

    void duplex(DuplexHandler handler, boolean switchProtocol) {
        duplex = handler;
        this.switchProtocol = switchProtocol;
    }

    /**
     * Runs the streaming body or duplex protocol the handler left, once: an app embedded in another
     * has run it by the time the outer handler returns.
     */
    void execute() throws Exception {
        Response.Streaming streaming = response.streamingBody();
        if (executed || duplex == null && streaming == null) return;
        executed = true;
        if (transport == null) throw new IllegalStateException("this exchange has no streaming transport");
        transport.bind(response, switchProtocol);
        if (duplex != null) duplex.execute(this);
        else streaming.write(transport);
    }

    public Duplex transport() {
        return transport;
    }
}

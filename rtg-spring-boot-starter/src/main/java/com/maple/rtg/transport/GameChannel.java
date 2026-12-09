package com.maple.rtg.transport;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.TooLongFrameException;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler.HandshakeComplete;
import io.netty.handler.timeout.ReadTimeoutHandler;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.maple.rtg.protocol.RoomEvent;

final class GameChannel extends SimpleChannelInboundHandler<Object> {
    private static final Logger LOG = LoggerFactory.getLogger(GameChannel.class);
    private final GameEndpoint endpoint;
    private final ObjectMapper json;
    private final ExecutorService sessions;
    private final boolean websocket;
    private final ArrayBlockingQueue<String> inbox = new ArrayBlockingQueue<>(64);
    private Future<?> worker;

    GameChannel(GameEndpoint endpoint, ObjectMapper json, ExecutorService sessions, boolean websocket) {
        this.endpoint = endpoint;
        this.json = json;
        this.sessions = sessions;
        this.websocket = websocket;
    }

    void start(Channel channel) {
        channel.pipeline().remove(ReadTimeoutHandler.class);
        String ip = ((InetSocketAddress) channel.remoteAddress()).getAddress().getHostAddress();
        worker = sessions.submit(() -> {
            try {
                var connection = endpoint.connect(event -> send(channel, event), () -> close(channel, 1000), ip);
                try {
                    while (channel.isActive()) connection.receive(inbox.take());
                } finally {
                    connection.disconnect();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                LOG.warn("Game connection failed", e);
                close(channel, 1011);
            }
        });
    }

    @Override public void userEventTriggered(ChannelHandlerContext ctx, Object event) throws Exception {
        if (event instanceof HandshakeComplete) start(ctx.channel());
        super.userEventTriggered(ctx, event);
    }

    @Override protected void channelRead0(ChannelHandlerContext ctx, Object message) {
        ByteBuf payload;
        if (message instanceof ByteBuf tcp) {
            payload = tcp;
        } else if (message instanceof TextWebSocketFrame text) {
            payload = text.content();
        } else if (message instanceof FullHttpRequest) {
            ctx.writeAndFlush(new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.NOT_FOUND))
                    .addListener(ChannelFutureListener.CLOSE);
            return;
        } else {
            close(ctx.channel(), 1003);
            return;
        }
        if (!ByteBufUtil.isText(payload, StandardCharsets.UTF_8)) {
            close(ctx.channel(), 1007);
        } else if (!inbox.offer(payload.toString(StandardCharsets.UTF_8))) {
            close(ctx.channel(), 1008);
        }
    }

    private void send(Channel channel, RoomEvent event) {
        if (!channel.isWritable()) {
            channel.close();
            return;
        }
        try {
            byte[] bytes = json.writeValueAsBytes(event);
            Object frame = websocket ? new TextWebSocketFrame(Unpooled.wrappedBuffer(bytes))
                    : channel.alloc().buffer(Integer.BYTES + bytes.length).writeInt(bytes.length).writeBytes(bytes);
            channel.writeAndFlush(frame).addListener(ChannelFutureListener.CLOSE_ON_FAILURE);
        } catch (JsonProcessingException e) {
            LOG.warn("Could not encode game event", e);
            close(channel, 1011);
        }
    }

    private void close(Channel channel, int code) {
        Object last = websocket ? new CloseWebSocketFrame(code, "") : Unpooled.EMPTY_BUFFER;
        channel.writeAndFlush(last).addListener(ChannelFutureListener.CLOSE);
    }

    @Override public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        if (worker != null) worker.cancel(true);
        super.channelInactive(ctx);
    }

    @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        if (websocket && worker != null && cause instanceof TooLongFrameException) close(ctx.channel(), 1009);
        else ctx.close();
    }
}

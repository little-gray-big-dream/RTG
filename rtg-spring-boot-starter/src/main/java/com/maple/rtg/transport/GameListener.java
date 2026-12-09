package com.maple.rtg.transport;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.ByteToMessageDecoder;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.websocketx.WebSocketFrameAggregator;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import io.netty.handler.timeout.ReadTimeoutHandler;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;

public final class GameListener implements AutoCloseable {
    static final int MAX_PAYLOAD = 8192;
    private final NioEventLoopGroup loops = new NioEventLoopGroup(2);
    private final ExecutorService sessions = Executors.newVirtualThreadPerTaskExecutor();
    private final GameEndpoint endpoint;
    private final ObjectMapper json;
    private final Channel server;

    GameListener(GameEndpoint endpoint, ObjectMapper json, String host, int port) {
        this.endpoint = endpoint;
        this.json = json;
        try {
            server = new ServerBootstrap().group(loops).channel(NioServerSocketChannel.class)
                    .childOption(ChannelOption.TCP_NODELAY, true)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override protected void initChannel(SocketChannel channel) {
                            channel.pipeline().addLast(new ReadTimeoutHandler(10), new ProtocolDetector());
                        }
                    }).bind(host, port).syncUninterruptibly().channel();
        } catch (Exception e) {
            loops.shutdownGracefully(0, 5, TimeUnit.SECONDS).syncUninterruptibly();
            sessions.close();
            throw new IllegalStateException("Could not bind RTG game listener to " + host + ":" + port, e);
        }
        LoggerFactory.getLogger(GameListener.class).info("RTG game listener bound to {}", server.localAddress());
    }

    private final class ProtocolDetector extends ByteToMessageDecoder {
        @Override protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
            if (in.readableBytes() < Integer.BYTES) return;
            boolean websocket = in.getInt(in.readerIndex()) == 0x47455420; // "GET "
            var handler = new GameChannel(endpoint, json, sessions, websocket);
            var pipeline = ctx.pipeline();
            if (websocket) {
                pipeline.addLast(new HttpServerCodec(), new HttpObjectAggregator(MAX_PAYLOAD),
                        new WebSocketServerProtocolHandler("/ws/v1", null, false, MAX_PAYLOAD),
                        new WebSocketFrameAggregator(MAX_PAYLOAD));
            } else {
                pipeline.addLast(new LengthFieldBasedFrameDecoder(MAX_PAYLOAD + Integer.BYTES,
                        0, Integer.BYTES, 0, Integer.BYTES));
            }
            pipeline.addLast(handler);
            if (!websocket) handler.start(ctx.channel());
            // Removing the detector forwards all buffered bytes to the selected decoder.
            pipeline.remove(this);
        }
    }

    public int port() {
        return ((InetSocketAddress) server.localAddress()).getPort();
    }

    @Override public synchronized void close() {
        if (loops.isTerminated()) return;
        server.close().syncUninterruptibly();
        loops.shutdownGracefully(0, 5, TimeUnit.SECONDS).syncUninterruptibly();
        sessions.close();
    }
}

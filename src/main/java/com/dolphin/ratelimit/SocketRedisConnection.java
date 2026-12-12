package com.dolphin.ratelimit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 零第三方依赖的 Redis 客户端:JDK Socket + RESP 协议子集。
 *
 * <p>只实现限流需要的命令(EVAL/AUTH/SELECT/PING)与响应类型(+/-/:/$/*)。
 * 单连接同步复用;IO 异常时关闭并在下次调用重连一次。
 */
public class SocketRedisConnection implements RedisConnection {

    private static final Logger log = LoggerFactory.getLogger(SocketRedisConnection.class);
    private static final byte[] CRLF = {'\r', '\n'};

    private final RateLimitProperties.Redis config;
    private Socket socket;
    private InputStream input;
    private OutputStream output;

    public SocketRedisConnection(RateLimitProperties.Redis config) {
        this.config = config;
    }

    @Override
    public synchronized Object execute(String... args) {
        IOException last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                ensureConnected();
                output.write(encodeCommand(args));
                output.flush();
                return readReply(input);
            } catch (RedisCommandException e) {
                throw e;
            } catch (IOException e) {
                last = e;
                closeQuietly();
            }
        }
        throw new IllegalStateException("Redis 不可用: " + (last == null ? "unknown" : last.getMessage()), last);
    }

    private void ensureConnected() throws IOException {
        if (socket != null && socket.isConnected() && !socket.isClosed()) {
            return;
        }
        int timeoutMillis = (int) Math.max(1, config.getTimeout().toMillis());
        Socket created = new Socket();
        created.connect(new InetSocketAddress(config.getHost(), config.getPort()), timeoutMillis);
        created.setSoTimeout(timeoutMillis);
        this.socket = created;
        this.input = created.getInputStream();
        this.output = created.getOutputStream();
        if (notBlank(config.getPassword())) {
            writeAndRead("AUTH", config.getPassword());
        }
        if (config.getDatabase() > 0) {
            writeAndRead("SELECT", String.valueOf(config.getDatabase()));
        }
        log.info("[rate-limit] Redis 已连接 {}:{} db={}", config.getHost(), config.getPort(),
                config.getDatabase());
    }

    private void writeAndRead(String... args) throws IOException {
        output.write(encodeCommand(args));
        output.flush();
        readReply(input);
    }

    static byte[] encodeCommand(String... args) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        write(buffer, "*" + args.length);
        for (String arg : args) {
            byte[] bytes = arg.getBytes(StandardCharsets.UTF_8);
            write(buffer, "$" + bytes.length);
            buffer.writeBytes(bytes);
            write(buffer, "");
        }
        return buffer.toByteArray();
    }

    static Object readReply(InputStream input) throws IOException {
        int type = input.read();
        if (type < 0) {
            throw new IOException("Redis 连接已关闭");
        }
        String line = readLine(input);
        return switch (type) {
            case '+' -> line;
            case '-' -> throw new RedisCommandException(line);
            case ':' -> Long.parseLong(line);
            case '$' -> {
                int length = Integer.parseInt(line);
                if (length < 0) {
                    yield null;
                }
                byte[] data = input.readNBytes(length);
                readLine(input);
                yield new String(data, StandardCharsets.UTF_8);
            }
            case '*' -> {
                int size = Integer.parseInt(line);
                if (size < 0) {
                    yield null;
                }
                List<Object> items = new ArrayList<>(size);
                for (int i = 0; i < size; i++) {
                    items.add(readReply(input));
                }
                yield items;
            }
            default -> throw new IOException("未知 RESP 类型: " + (char) type);
        };
    }

    private static String readLine(InputStream input) throws IOException {
        StringBuilder line = new StringBuilder();
        int current;
        while ((current = input.read()) >= 0) {
            if (current == '\r') {
                int next = input.read();
                if (next == '\n') {
                    return line.toString();
                }
                line.append((char) current);
                if (next >= 0) {
                    line.append((char) next);
                }
            } else {
                line.append((char) current);
            }
        }
        throw new IOException("Redis 响应不完整");
    }

    private static void write(ByteArrayOutputStream buffer, String text) {
        buffer.writeBytes(text.getBytes(StandardCharsets.UTF_8));
        buffer.writeBytes(CRLF);
    }

    private void closeQuietly() {
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) {
            // ignore
        }
        socket = null;
        input = null;
        output = null;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /** Redis 返回错误响应(-ERR ...) */
    public static final class RedisCommandException extends RuntimeException {
        public RedisCommandException(String message) {
            super(message);
        }
    }
}

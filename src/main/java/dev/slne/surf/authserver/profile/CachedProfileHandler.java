package dev.slne.surf.authserver.profile;

import dev.slne.surf.authserver.MinecraftId;
import io.micrometer.core.instrument.Counter;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.handler.codec.http.HttpResponse;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpStatusClass;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.LastHttpContent;
import io.netty.util.ReferenceCountUtil;
import java.util.Optional;

/**
 * Answers requests for fresh cached profiles in the Netty pipeline, before they reach Spring.
 *
 * <p>Every other request passes through unchanged. While Spring still owes a response on the
 * connection, all requests pass through, because HTTP/1.1 responses keep the order of the requests.
 *
 * <p>Reactor Netty does not see the requests answered here, so this handler controls the reads
 * after them: it asks for the next one itself, but not before the client has taken enough of the
 * answers. Reactor Netty takes the control back with the next request it handles.
 *
 * <p>Belongs to one connection and runs on its event loop.
 */
final class CachedProfileHandler extends ChannelDuplexHandler {

    private static final String PATH = "/session/minecraft/profile/";

    private final ProfileDirectory directory;
    private final Counter answers;
    private int responsesOwedBySpring;
    private boolean isDiscardingRequest;
    private boolean isNextReadDue;

    CachedProfileHandler(ProfileDirectory directory, Counter answers) {
        this.directory = directory;
        this.answers = answers;
    }

    @Override
    public void channelRead(ChannelHandlerContext context, Object message) {
        if (message instanceof HttpRequest request) {
            Optional<byte[]> profile = findProfile(request);
            isDiscardingRequest = profile.isPresent();
            if (profile.isPresent()) {
                context.channel().config().setAutoRead(false);
                context.write(response(profile.get()), context.voidPromise());
                answers.increment();
                isNextReadDue = true;
            } else {
                responsesOwedBySpring++;
            }
        }

        if (!isDiscardingRequest) {
            context.fireChannelRead(message);
            return;
        }

        if (message instanceof LastHttpContent) {
            isDiscardingRequest = false;
        }

        ReferenceCountUtil.release(message);
    }

    @Override
    public void channelReadComplete(ChannelHandlerContext context) {
        context.flush();
        readNextRequest(context);
        context.fireChannelReadComplete();
    }

    @Override
    public void channelWritabilityChanged(ChannelHandlerContext context) {
        readNextRequest(context);
        context.fireChannelWritabilityChanged();
    }

    @Override
    public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
        if (message instanceof LastHttpContent && !isInformational(message)) {
            responsesOwedBySpring--;
        }

        context.write(message, promise);
    }

    private void readNextRequest(ChannelHandlerContext context) {
        if (isNextReadDue && context.channel().isWritable()) {
            isNextReadDue = false;
            context.read();
        }
    }

    private Optional<byte[]> findProfile(HttpRequest request) {
        if (responsesOwedBySpring > 0 || !isPlainProfileRequest(request)) {
            return Optional.empty();
        }

        int queryStart = request.uri().indexOf('?');
        int idEnd = queryStart < 0 ? request.uri().length() : queryStart;

        return MinecraftId.parse(request.uri().substring(PATH.length(), idEnd))
            .flatMap(directory::findFreshProfile);
    }

    /**
     * Leaves everything unusual to Reactor Netty, such as a request with a body.
     */
    private static boolean isPlainProfileRequest(HttpRequest request) {
        return request.uri().startsWith(PATH)
            && HttpMethod.GET.equals(request.method())
            && HttpVersion.HTTP_1_1.equals(request.protocolVersion())
            && request.decoderResult().isSuccess()
            && HttpUtil.isKeepAlive(request)
            && !request.headers().contains(HttpHeaderNames.CONTENT_LENGTH)
            && !request.headers().contains(HttpHeaderNames.TRANSFER_ENCODING)
            && !request.headers().contains(HttpHeaderNames.EXPECT);
    }

    private static HttpResponse response(byte[] profile) {
        var response = new DefaultFullHttpResponse(
            HttpVersion.HTTP_1_1,
            HttpResponseStatus.OK,
            Unpooled.wrappedBuffer(profile)
        );
        response.headers()
            .set(HttpHeaderNames.CONTENT_TYPE, HttpHeaderValues.APPLICATION_JSON)
            .setInt(HttpHeaderNames.CONTENT_LENGTH, profile.length);

        return response;
    }

    private static boolean isInformational(Object message) {
        return message instanceof HttpResponse response
            && response.status().codeClass() == HttpStatusClass.INFORMATIONAL;
    }
}

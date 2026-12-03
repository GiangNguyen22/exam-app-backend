package com.android.app.exam_app_backend.config;

import com.android.app.exam_app_backend.security.JwtTokenProvider;
import com.android.app.exam_app_backend.security.TokenRevocationService;
import com.android.app.exam_app_backend.service.ProctoringEventService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.util.StringUtils;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    public static final String WS_PROCTORING_ENDPOINT = "/ws-proctoring";
    private static final Pattern TOPIC_EXAM_MONITOR_PATTERN = Pattern.compile("^/topic/exam/(\\d+)/monitor$");
    private static final Pattern QUEUE_STUDENT_ALERT_PATTERN = Pattern.compile("^/queue/student/(\\d+)/alerts$");

    private final JwtTokenProvider jwtTokenProvider;
    private final TokenRevocationService tokenRevocationService;
    private final UserDetailsService userDetailsService;
    private final ObjectProvider<ProctoringEventService> proctoringEventServiceProvider;

    public WebSocketConfig(JwtTokenProvider jwtTokenProvider,
                           TokenRevocationService tokenRevocationService,
                           UserDetailsService userDetailsService,
                           ObjectProvider<ProctoringEventService> proctoringEventServiceProvider) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.tokenRevocationService = tokenRevocationService;
        this.userDetailsService = userDetailsService;
        this.proctoringEventServiceProvider = proctoringEventServiceProvider;
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry config) {
        config.enableSimpleBroker("/topic", "/queue");
        config.setApplicationDestinationPrefixes("/app");
        config.setUserDestinationPrefix("/user");
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint(WS_PROCTORING_ENDPOINT).setAllowedOriginPatterns("*");
        registry.addEndpoint(WS_PROCTORING_ENDPOINT).setAllowedOriginPatterns("*").withSockJS();
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
                if (accessor == null || accessor.getCommand() == null) {
                    return message;
                }

                if (StompCommand.CONNECT.equals(accessor.getCommand())) {
                    authenticateStompConnection(accessor);
                } else if (StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
                    authorizeStompSubscription(accessor);
                }
                return message;
            }
        });
    }

    private void authenticateStompConnection(StompHeaderAccessor accessor) {
        if (accessor.getUser() instanceof Authentication && ((Authentication) accessor.getUser()).isAuthenticated()) {
            return;
        }
        String bearer = accessor.getFirstNativeHeader("Authorization");
        String jwt = (StringUtils.hasText(bearer) && bearer.startsWith("Bearer ")) ? bearer.substring(7) : null;
        if (!StringUtils.hasText(jwt) || tokenRevocationService.isTokenRevoked(jwt) || !jwtTokenProvider.validateToken(jwt)) {
            throw new AccessDeniedException("WebSocket connection requires a valid JWT Bearer token.");
        }
        String username = jwtTokenProvider.getUsernameFromJWT(jwt);
        UserDetails userDetails = userDetailsService.loadUserByUsername(username);
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                userDetails, null, userDetails.getAuthorities());
        accessor.setUser(auth);
    }

    private void authorizeStompSubscription(StompHeaderAccessor accessor) {
        if (!(accessor.getUser() instanceof Authentication)) {
            throw new AccessDeniedException("Unauthenticated WebSocket subscription rejected.");
        }
        Authentication auth = (Authentication) accessor.getUser();
        String destination = accessor.getDestination();
        if (!StringUtils.hasText(destination)) {
            throw new AccessDeniedException("Missing STOMP subscription destination.");
        }

        ProctoringEventService service = proctoringEventServiceProvider.getIfAvailable();
        if (service == null) {
            return;
        }

        Matcher monitorMatcher = TOPIC_EXAM_MONITOR_PATTERN.matcher(destination);
        if (monitorMatcher.matches()) {
            Long targetId = Long.parseLong(monitorMatcher.group(1));
            service.verifyMonitorSubscriptionAccess(targetId, auth);
            return;
        }

        Matcher alertMatcher = QUEUE_STUDENT_ALERT_PATTERN.matcher(destination);
        if (alertMatcher.matches()) {
            Long studentId = Long.parseLong(alertMatcher.group(1));
            service.verifyStudentAlertSubscriptionAccess(studentId, auth);
        }
    }
}

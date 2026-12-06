package com.captus.api.domain.user.service.oauth;

import com.captus.api.domain.user.type.OauthProvider;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
public class OauthProviderClientRegistry {

    private final Map<OauthProvider, OauthProviderClient> clients;

    public OauthProviderClientRegistry(List<OauthProviderClient> clients) {
        this.clients =
                clients.stream()
                        .collect(
                                Collectors.toUnmodifiableMap(
                                        OauthProviderClient::provider, Function.identity()));
    }

    public OauthProviderClient get(OauthProvider provider) {
        OauthProviderClient client = clients.get(provider);
        if (client == null) {
            throw new IllegalArgumentException("지원하지 않는 OAuth provider입니다.");
        }
        return client;
    }
}

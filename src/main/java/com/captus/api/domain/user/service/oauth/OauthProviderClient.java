package com.captus.api.domain.user.service.oauth;

import com.captus.api.domain.user.type.OauthProvider;
import java.net.URI;

public interface OauthProviderClient {

    OauthProvider provider();

    URI authorizationUri(String state);

    OauthProfile fetchProfile(String code, String state);
}

package com.birmessenger.protocol.email

import android.content.Context
import android.content.Intent
import android.net.Uri
import net.openid.appauth.AuthorizationRequest
import net.openid.appauth.AuthorizationService
import net.openid.appauth.AuthorizationServiceConfiguration
import net.openid.appauth.ResponseTypeValues

/**
 * Custom Tabs OAuth2 PKCE helper using AppAuth (zero embedded login WebView).
 */
class EmailOAuthHelper(
    private val context: Context,
) {
    fun buildAuthIntent(
        authEndpoint: String,
        tokenEndpoint: String,
        clientId: String,
        scope: String,
    ): Intent {
        val serviceConfig =
            AuthorizationServiceConfiguration(
                Uri.parse(authEndpoint),
                Uri.parse(tokenEndpoint),
            )
        val request =
            AuthorizationRequest
                .Builder(
                    serviceConfig,
                    clientId,
                    ResponseTypeValues.CODE,
                    Uri.parse(REDIRECT_URI),
                ).setScope(scope)
                .build()
        val authService = AuthorizationService(context)
        return authService.getAuthorizationRequestIntent(request)
    }

    companion object {
        const val REDIRECT_URI = "com.birmessenger.oauth://callback"
    }
}

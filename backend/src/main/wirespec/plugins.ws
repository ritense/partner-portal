/*
 Where one external-plugin case tab's iframe points, and what to tell it when it loads.

 Valtimo answers this itself — the portal never composes a bundle URL out of a host name and a
 plugin id, because a tab's `contentKey` is `{configurationId}[:{bundleKey}]` and resolving that
 to a bundle is Valtimo's job. The portal asks, and forwards.

 `context` is a raw JSON string for the same reason `CaseWidgetDto.properties` is: the portal
 hands it back to the plugin unchanged — into the `init` message and, from Phase 3, into every
 data call — and modelling Valtimo's shape here would only create something to keep in step.
*/
type PluginTabDto {
    bundleUrl: String,
    configurationId: String,
    context: String
}

/*
 404, not 403, for a case or tab the caller may not see — the neutral answer `GetCaseWidgetTab`
 beside it gives, so a refusal cannot confirm a case exists. 403 stays in the arms because a
 refusal raised by Spring Security itself is passed through by AppExceptionHandler.
*/
endpoint GetCasePluginTab GET /api/v1/cases/{caseId: String}/plugin-tabs/{tabKey: String} -> {
    200 -> PluginTabDto
    403 -> ErrorResponseDto
    404 -> ErrorResponseDto
    500 -> ErrorResponseDto
}

/*
 One call the plugin's frame wanted to make, relayed to the plugin's own backend.

 The frame holds no credential of any kind, so it cannot make this call itself: it emits a
 `proxyRequest` and the parent document posts it here. The BFF then asks the same question it
 asks everywhere else — may this user see this case — mints a short-lived user token through
 Valtimo with the partner's own token, and calls the plugin host with it. The partner's identity
 survives all the way into `gzacApi.asUser` inside the sandbox, which is what lets Valtimo's PBAC
 be the only gate on the conversation.

 `method` and `path` are the plugin's own, not Valtimo's — `/berichten`, `/gelezen`, `/reactie`,
 `/gebruikers`. `query` and `body` are raw JSON forwarded verbatim, like `PluginTabDto.context`
 above and for the same reason: the shapes are the plugin's and modelling them here would only
 create something to keep in step.
*/
type PluginDataRequestDto {
    method: String,
    path: String,
    query: String?,
    body: String?
}

/*
 The plugin's answer, status and all.

 `status` is the plugin's, carried *inside* a 200 rather than becoming the HTTP status: the relay
 succeeded even when the plugin said no, and the plugin's SDK resolves its promise on any status
 and rejects only on `error`. Collapsing the two would turn "the plugin refused this edit" into
 "the Partnerportaal is broken".
*/
type PluginDataResponseDto {
    status: Integer,
    body: String
}

endpoint PostCasePluginTabData POST PluginDataRequestDto /api/v1/cases/{caseId: String}/plugin-tabs/{tabKey: String}/data -> {
    200 -> PluginDataResponseDto
    403 -> ErrorResponseDto
    404 -> ErrorResponseDto
    500 -> ErrorResponseDto
}

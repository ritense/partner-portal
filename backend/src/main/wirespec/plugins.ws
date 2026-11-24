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

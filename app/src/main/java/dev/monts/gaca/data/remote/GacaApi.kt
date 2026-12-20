package dev.monts.gaca.data.remote

import kotlinx.serialization.json.JsonObject
import okhttp3.RequestBody
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * Matches the gaca-api schema (<base>/api/openapi.json). Base URL always ends in
 * `/api/` (see [dev.monts.gaca.data.local.SettingsStore]), so every path here
 * is relative to that and carries no leading slash.
 */
interface GacaApi {

    /** This phone leaves the server: its credential stops working. */
    @DELETE("devices/me")
    suspend fun unpairThisDevice()

    @GET("auth/me")
    suspend fun me(): UserResponse

    @GET("agent")
    suspend fun getAgentStatus(): AgentStatusDto

    @GET("crew")
    suspend fun getCrew(): CrewDto

    @POST("crew")
    suspend fun addCrewMember(@Body body: CrewMemberCreateRequest): CrewDto

    @PUT("crew/{name}")
    suspend fun updateCrewMember(@Path("name") name: String, @Body body: CrewMemberUpdateRequest): CrewDto

    @DELETE("crew/{name}")
    suspend fun removeCrewMember(@Path("name") name: String): CrewDto

    @POST("crew/{name}/default")
    suspend fun setDefaultCrewMember(@Path("name") name: String): CrewDto

    @GET("heartbeat/settings")
    suspend fun getHeartbeatSettings(): HeartbeatSettingsDto

    /** Partial: send only what changes. The body is a JsonObject (not a data class) because
     * clearing a pause means sending an explicit `"paused_until": null`, which the app's Json
     * (explicitNulls = false) would drop from a class property. */
    @PUT("heartbeat/settings")
    suspend fun updateHeartbeatSettings(@Body body: JsonObject): HeartbeatSettingsDto

    @GET("briefings")
    suspend fun getBriefing(@Query("date") date: String): BriefingDto

    @GET("crew/{name}/profile")
    suspend fun getCrewProfile(@Path("name") name: String): CrewProfileDto

    @GET("crew/{name}/skills")
    suspend fun getSkills(
        @Path("name") name: String,
        @Query("sort") sort: String? = null,
    ): List<SkillDto>

    @GET("automations")
    suspend fun listAutomations(
        @Query("crew") crew: String? = null,
        @Query("include_done") includeDone: Boolean = false,
    ): AutomationListDto

    @GET("crew/{name}/automations/{id}/runs")
    suspend fun getAutomationRuns(
        @Path("name") name: String,
        @Path("id") id: String,
        @Query("limit") limit: Int = 20,
    ): List<AutomationRunDto>

    /** A request, not an instant start: the engine begins on its next tick (about a minute). */
    @POST("crew/{name}/automations/{id}/run")
    suspend fun runAutomation(@Path("name") name: String, @Path("id") id: String): AutomationDto

    @POST("alerts")
    suspend fun createAlert(@Body body: AlertCreateRequest): AlertDto

    @GET("alerts")
    suspend fun listAlerts(
        @Query("status") statuses: List<String>? = null,
        @Query("severity") severities: List<String>? = null,
        @Query("crew") crew: List<String>? = null,
        @Query("limit") limit: Int = 50,
    ): AlertListDto

    @GET("alerts/{id}")
    suspend fun getAlert(@Path("id") id: String): AlertDto

    @POST("alerts/{id}/close")
    suspend fun closeAlert(@Path("id") id: String, @Body body: AlertCloseRequest): AlertDto

    /** Tap one of the alert's actions; returns the alert with the run in flight. */
    @POST("alerts/{id}/actions/{index}/run")
    suspend fun runAlertAction(@Path("id") id: String, @Path("index") index: Int): AlertDto

    @POST("alerts/{id}/take-to-chat")
    suspend fun takeAlertToChat(@Path("id") id: String, @Body body: AlertTakeToChatRequest): TakeToChatDto

    @POST("alerts/{id}/delegate")
    suspend fun delegateAlert(@Path("id") id: String, @Body body: AlertDelegateRequest): AlertDto

    /** `state=open` is pending plus fired. The app never lists reminders for a screen of its own. */
    @GET("reminders")
    suspend fun listReminders(@Query("state") state: String = "open"): ReminderListDto

    @PATCH("reminders/{id}")
    suspend fun updateReminder(@Path("id") id: String, @Body body: ReminderUpdateRequest): ReminderDto

    @GET("sessions")
    suspend fun listSessions(): SessionListDto

    @POST("sessions")
    suspend fun createSession(@Body body: SessionCreateRequest): SessionDto

    @GET("sessions/{id}")
    suspend fun getSession(@Path("id") id: String): SessionDetailDto

    @POST("sessions/{id}/messages")
    suspend fun postMessage(@Path("id") id: String, @Body body: MessageCreateRequest): MessageAcceptedDto

    /** Raw image bytes as the body (the API takes JPEG/PNG/WebP/GIF up to 2 MB). */
    @POST("sessions/{id}/attachments")
    suspend fun uploadAttachment(@Path("id") id: String, @Body body: RequestBody): AttachmentDto

    @GET("artifacts")
    suspend fun listArtifacts(
        @Query("include_archived") includeArchived: Boolean = false,
        @Query("limit") limit: Int = 200,
    ): ArtifactListDto

    /** Saves the owner's drag-and-drop order: these ids first, in this order. */
    @PUT("artifacts/order")
    suspend fun reorderArtifacts(@Body body: ArtifactOrderRequest): ArtifactListDto

    @GET("artifacts/{id}")
    suspend fun getArtifact(@Path("id") id: String): ArtifactDto

    @PATCH("artifacts/{id}")
    suspend fun patchArtifact(@Path("id") id: String, @Body body: ArtifactPatchRequest): ArtifactDto

    @DELETE("artifacts/{id}")
    suspend fun deleteArtifact(@Path("id") id: String)

    @POST("artifacts/{id}/opened")
    suspend fun markArtifactOpened(@Path("id") id: String)

    @POST("push/register")
    suspend fun registerPushToken(@Body body: PushTokenRegisterRequest)

    @POST("push/unregister")
    suspend fun unregisterPushToken(@Body body: PushTokenUnregisterRequest)

    // ── GACA Cloud link (the server forwards to the cloud; the app never does) ──

    @GET("cloud/link")
    suspend fun getCloudLink(): CloudLinkStatusDto

    @POST("cloud/link/start")
    suspend fun startCloudLink(@Body body: CloudLinkStartRequest): CloudLinkStartedDto

    @POST("cloud/link/poll")
    suspend fun pollCloudLink(): CloudLinkPollDto

    /** The cloud's gallery, read through the server. Null parameters are left out of the request. */
    @GET("cloud/templates")
    suspend fun listTemplates(
        @Query("q") query: String? = null,
        @Query("limit") limit: Int? = null,
        @Query("cursor") cursor: String? = null,
    ): TemplateListDto

    /** Makes a private copy of a template on this server. Answers with the new page. */
    @POST("cloud/templates/{id}/install")
    suspend fun installTemplate(@Path("id") id: String): ArtifactDto

    @GET("artifacts/{id}/move-preview")
    suspend fun movePreview(@Path("id") id: String): MovePreviewDto

    /** Blocks until the move is done (it uploads, then checks the cloud copy), so use the long-timeout client. */
    @POST("artifacts/{id}/move-to-cloud")
    suspend fun moveToCloud(@Path("id") id: String, @Body body: MoveRequestDto): MoveResultDto

    @POST("cloud/gacabits/{id}/validations")
    suspend fun runValidation(@Path("id") id: String, @Body body: ValidationRunRequestDto): ValidationReportDto

    /** What publishing would put out, for a private page and a cloud page alike. Nothing is published. */
    @POST("artifacts/{id}/publish-check")
    suspend fun runPublishCheck(@Path("id") id: String, @Body body: PublishCheckRequestDto): ValidationReportDto

    /** Publishes what the person confirmed. The server decides whether the page is private or in the cloud. */
    @POST("artifacts/{id}/publish")
    suspend fun publish(@Path("id") id: String, @Body body: PublishRequestDto): TemplateDto

    /** Brings a cloud page you own back here. Blocks until it has arrived, so use the long-timeout client. */
    @POST("artifacts/{id}/bring-home")
    suspend fun bringHome(@Path("id") id: String, @Body body: BringHomeRequestDto): BringHomeResultDto

    @POST("artifacts/{id}/undo-bring-home")
    suspend fun undoBringHome(@Path("id") id: String): UndoResultDto

    /** A member leaves a page shared with them. The owner can't (the cloud refuses). */
    @POST("cloud/gacabits/{id}/leave")
    suspend fun leaveGacabit(@Path("id") id: String)

    @POST("cloud/gacabits/{id}/invites")
    suspend fun createInvite(@Path("id") id: String, @Body body: InviteCreateRequestDto): InviteLinkDto

    @POST("cloud/invites/preview")
    suspend fun previewInvite(@Body body: InviteTokenDto): InvitePreviewDto

    @POST("cloud/invites/redeem")
    suspend fun redeemInvite(@Body body: InviteTokenDto): RedeemedDto

    @PUT("cloud/agent-access")
    suspend fun setCloudAgentAccess(@Body body: CloudAgentAccessRequest): CloudLinkStatusDto

    @DELETE("cloud/link")
    suspend fun unlinkCloud(@Query("force") force: Boolean = false): CloudUnlinkedDto
}

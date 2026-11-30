package com.zelpx.app

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import android.net.Uri
import java.net.URLEncoder
import java.io.OutputStreamWriter
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

class NativeAuthRepository(context: Context) {
    private val prefs = context.getSharedPreferences("zelpx_native_auth", Context.MODE_PRIVATE)
    private val baseUrl = "https://zsrnjkndgbchfxibxiyd.supabase.co"
    private val publishableKey = "sb_publishable_prE7ENnFQaUGIq3h8U_uAQ_V9SjuBnb"

    data class AuthResult(val accessToken: String, val refreshToken: String, val userId: String, val email: String?)
    fun currentAccessToken(): String? = prefs.getString("access_token", null)
    fun currentRefreshToken(): String? = prefs.getString("refresh_token", null)
    fun currentUserId(): String? = prefs.getString("user_id", null)
    fun currentEmail(): String? = prefs.getString("email", null)

    @Synchronized private fun validAccessToken(): String {
        val access = prefs.getString("access_token", null)
            ?: throw IllegalStateException("Please sign in again.")
        val refresh = prefs.getString("refresh_token", null)
            ?: throw IllegalStateException("Your session cannot be refreshed. Please sign in again.")
        val expiresAt = runCatching {
            val payload = access.split(".").getOrNull(1) ?: return@runCatching 0L
            val decoded = String(android.util.Base64.decode(
                payload + "=".repeat((4 - payload.length % 4) % 4),
                android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP
            ), Charsets.UTF_8)
            JSONObject(decoded).optLong("exp", 0L)
        }.getOrDefault(0L)
        if (expiresAt > System.currentTimeMillis() / 1000L + 60L) return access
        return try {
            val refreshed = request(
                "/auth/v1/token?grant_type=refresh_token",
                JSONObject().put("refresh_token", refresh),
                "POST"
            )
            saveSession(refreshed).accessToken
        } catch (error: Exception) {
            prefs.edit().clear().apply()
            throw IllegalStateException("Your session expired. Please sign in again.", error)
        }
    }

    @Synchronized fun signInWithProviderToken(provider: String, token: String, isAccessToken: Boolean = false): AuthResult {
        require(provider == "google" || provider == "facebook") { "Unsupported sign-in provider." }
        require(token.isNotBlank()) { "The provider did not return a valid sign-in token." }
        // Supabase's id_token grant expects the provider token in the id_token
        // field for both Google and Facebook. Facebook's SDK calls its value an
        // access token, but Supabase's Facebook native sign-in flow still passes
        // that value as id_token (not as a standalone access_token field).
        val body = JSONObject()
            .put("provider", provider)
            .put("id_token", token)
        return saveSession(request("/auth/v1/token?grant_type=id_token", body, "POST"))
    }

    fun createOAuthUrl(provider: String, role: String): String {
        require(provider == "google" || provider == "facebook") { "Unsupported sign-in provider." }
        require(role == "customer" || role == "contractor") { "Choose an account type first." }
        val random = java.security.SecureRandom()
        val bytes = ByteArray(32).also { random.nextBytes(it) }
        val verifier = android.util.Base64.encodeToString(bytes, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = android.util.Base64.encodeToString(digest, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        prefs.edit().putString("oauth_code_verifier", verifier).putString("oauth_pending_role", role).apply()
        return Uri.Builder().scheme("https").authority("zsrnjkndgbchfxibxiyd.supabase.co")
            .path("/auth/v1/authorize").appendQueryParameter("provider", provider)
            .appendQueryParameter("redirect_to", "com.zelpx.mobile://auth/callback")
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "s256").build().toString()
    }

    // Backward-compatible entry points used by the legacy native login screen.
    fun createFacebookOAuthUrl(role: String): String = createOAuthUrl("facebook", role)

    @Synchronized fun exchangeOAuthCode(code: String): Pair<AuthResult, String> {
        require(code.isNotBlank()) { "Facebook authorization did not return a code." }
        val verifier = prefs.getString("oauth_code_verifier", null)
            ?: throw IllegalStateException("The sign-in session expired. Please try signing in again.")
        val role = prefs.getString("oauth_pending_role", null) ?: "customer"
        val result = saveSession(request("/auth/v1/token?grant_type=pkce",
            JSONObject().put("auth_code", code).put("code_verifier", verifier), "POST"))
        prefs.edit().remove("oauth_code_verifier").remove("oauth_pending_role").apply()
        return Pair(result, role)
    }

    @Synchronized fun exchangeFacebookOAuthCode(code: String): Pair<AuthResult, String> = exchangeOAuthCode(code)

    @Synchronized fun signInWithPassword(email: String, password: String): AuthResult {
        require(email.isNotBlank() && password.isNotBlank()) { "Enter your email and password." }
        return saveSession(request("/auth/v1/token?grant_type=password", JSONObject().put("email", email.trim()).put("password", password), "POST"))
    }

    fun signUpCustomer(email: String, password: String, fullName: String, phone: String): JSONObject {
        require(email.isNotBlank() && password.length >= 8 && fullName.isNotBlank() && phone.isNotBlank()) {
            "Enter your name, phone, email, and a password with at least 8 characters."
        }
        return request("/auth/v1/signup", JSONObject()
            .put("email", email.trim()).put("password", password)
            .put("data", JSONObject().put("full_name", fullName.trim()).put("phone", phone.trim()).put("account_type", "customer")), "POST")
    }


    fun signUpContractor(email: String, password: String, metadata: JSONObject): JSONObject {
        require(email.isNotBlank() && password.length >= 8) { "Enter a valid email and a password with at least 8 characters." }
        require(metadata.optString("full_name").isNotBlank() && metadata.optString("phone").isNotBlank() &&
            metadata.optString("company_name").isNotBlank() && metadata.optString("service_address").isNotBlank() &&
            metadata.optString("service_city").isNotBlank() && metadata.optString("service_state").matches(Regex("[A-Z]{2}")) &&
            metadata.optString("service_zip_code").matches(Regex("[0-9]{5}"))) {
            "Complete your name, phone, company, business address, city, state and 5-digit ZIP code."
        }
        val result = try {
            request("/auth/v1/signup", JSONObject()
                .put("email", email.trim()).put("password", password)
                .put("data", metadata.put("account_type", "contractor")), "POST")
        } catch (error: Exception) {
            val detail = error.message.orEmpty()
            when {
                detail.contains("phone", true) && (detail.contains("duplicate", true) || detail.contains("unique", true)) ->
                    throw IllegalStateException("This phone number is already registered. Sign in to your existing account or use a different phone number.")
                (detail.contains("email", true) || detail.contains("user already", true) || detail.contains("already registered", true)) &&
                    (detail.contains("already", true) || detail.contains("registered", true) || detail.contains("exists", true)) ->
                    throw IllegalStateException("This email is already registered. Sign in to your existing account or use a different email.")
                else -> throw error
            }
        }
        if (result.has("access_token")) saveSession(result)
        return result
    }

    fun loadServiceCategoryProfessionMap(): org.json.JSONArray =
        request("/rest/v1/service_category_profession_map?select=category_id,profession_id,mapping_status,mapping_note", null, "GET", requireToken())
            .optJSONArray("data") ?: org.json.JSONArray()


    fun syncContractorSignupMetadata() {
        val token = currentAccessToken() ?: return
        val user = request("/auth/v1/user", null, "GET", validAccessToken())
        val metadata = user.optJSONObject("user_metadata") ?: return
        val professionIds = metadata.optJSONArray("zelpx_signup_profession_ids") ?: org.json.JSONArray()
        val categoryIds = metadata.optJSONArray("zelpx_signup_service_category_ids") ?: org.json.JSONArray()
        if (professionIds.length() == 0 && categoryIds.length() == 0 &&
            !metadata.has("license_number") && !metadata.has("has_license")) return
        val contractorId = currentContractorId()
        val userId = requireUserId()
        val contractorUpdate = JSONObject()
            .put("has_license", metadata.optBoolean("has_license", false))
            .put("license_number", metadata.opt("license_number") ?: JSONObject.NULL)
            .put("license_state", metadata.opt("license_state") ?: JSONObject.NULL)
            .put("license_type", metadata.opt("license_type") ?: JSONObject.NULL)
            .put("license_number_2", metadata.opt("license_number_2") ?: JSONObject.NULL)
            .put("license_state_2", metadata.opt("license_state_2") ?: JSONObject.NULL)
            .put("license_type_2", metadata.opt("license_type_2") ?: JSONObject.NULL)
            .put("insurance_agency_name", metadata.opt("insurance_agency_name") ?: JSONObject.NULL)
            .put("insurance_agent_phone", metadata.opt("insurance_agent_phone") ?: JSONObject.NULL)
            .put("insurance_expiration_date", metadata.opt("insurance_expiration_date") ?: JSONObject.NULL)
            .put("service_latitude", metadata.opt("service_latitude") ?: JSONObject.NULL)
            .put("service_longitude", metadata.opt("service_longitude") ?: JSONObject.NULL)
        request("/rest/v1/contractors?id=" + URLEncoder.encode("eq.$contractorId", "UTF-8"), contractorUpdate, "PATCH", validAccessToken())

        val existing = request("/rest/v1/contractor_service_categories?select=category_id&contractor_id=" +
            URLEncoder.encode("eq.$contractorId", "UTF-8"), null, "GET", validAccessToken()).optJSONArray("data") ?: org.json.JSONArray()
        val existingIds = (0 until existing.length()).mapNotNull { existing.optJSONObject(it)?.optString("category_id") }.toSet()
        for (i in 0 until categoryIds.length()) {
            val id = categoryIds.optString(i)
            if (id.isNotBlank() && id !in existingIds) {
                request("/rest/v1/contractor_service_categories", JSONObject().put("contractor_id", contractorId).put("category_id", id), "POST", validAccessToken())
            }
        }

        val state = metadata.optString("service_state").uppercase()
        if (professionIds.length() > 0 && state.matches(Regex("[A-Z]{2}"))) {
            val role = if (metadata.optString("zelpx_signup_work_role") == "employee") "employee" else "independent"
            val current = loadContractorQualifications(state)
            val currentIds = (0 until current.length()).mapNotNull { current.optJSONObject(it)?.optString("profession_id") }.toSet()
            val rules = loadRoleEligibilityRules(state, role)
            for (i in 0 until professionIds.length()) {
                val id = professionIds.optString(i)
                if (id.isBlank() || id in currentIds) continue
                val rule = (0 until rules.length()).mapNotNull { rules.optJSONObject(it) }.firstOrNull { it.optString("profession_id") == id }
                val required = rule?.optString("requirement_status") == "required" ||
                    (rule?.optString("requirement_status") == "conditional" && role == "independent")
                val row = JSONObject().put("contractor_id", contractorId).put("profession_id", id)
                    .put("state_code", state).put("work_role", role)
                    .put("license_required_at_registration", required)
                    .put("verification_status", if (required) "not_submitted" else if (rule?.optString("requirement_status") == "not_required") "not_required" else "pending")
                    .put("license_number", if (required) metadata.opt("license_number") ?: JSONObject.NULL else JSONObject.NULL)
                    .put("license_type", if (required) metadata.opt("license_type") ?: JSONObject.NULL else JSONObject.NULL)
                    .put("issuing_authority", if (required) rule?.opt("licensing_authority") ?: JSONObject.NULL else JSONObject.NULL)
                request("/rest/v1/contractor_profession_qualifications", row, "POST", validAccessToken())
            }
        }
        request("/auth/v1/user", JSONObject().put("data", JSONObject()
            .put("zelpx_signup_profession_ids", JSONObject.NULL)
            .put("zelpx_signup_service_category_ids", JSONObject.NULL)), "PUT", validAccessToken())
    }

    fun sendPasswordReset(email: String) {
        require(email.isNotBlank()) { "Enter your email address." }
        request("/auth/v1/recover?redirect_to=" + URLEncoder.encode("https://app.zelpx.com/reset-password", "UTF-8"),
            JSONObject().put("email", email.trim()), "POST")
    }

    fun currentProfileRole(): String {
        val token = validAccessToken()
        val id = currentUserId() ?: throw IllegalStateException("Please sign in again.")
        val encodedId = URLEncoder.encode("eq.$id", "UTF-8")
        val response = request("/rest/v1/profiles?select=role&id=$encodedId", null, "GET", token)
        val rows = response.optJSONArray("data")
        if (rows == null || rows.length() == 0) throw IllegalStateException("Your ZELPX profile is not ready yet. Please contact support.")
        return rows.getJSONObject(0).optString("role")
    }

    fun loadCustomerRequestContext(): JSONObject {
        val token = validAccessToken()
        val id = requireUserId()
        val query = "select=phone,phone_verified_at,phone_verified_number,customer_address,customer_city,customer_state,customer_zip_code,customer_latitude,customer_longitude,customer_address_verified_at&id=" +
            URLEncoder.encode("eq.$id", "UTF-8") + "&limit=1"
        val rows = request("/rest/v1/profiles?$query", null, "GET", token).optJSONArray("data")
            ?: throw IllegalStateException("Could not load your customer profile.")
        if (rows.length() == 0) throw IllegalStateException("Customer profile not found.")
        return rows.getJSONObject(0)
    }

    fun submitCustomerServiceRequest(serviceType: String, details: String, preferredTime: String,
        budgetChoice: String, budgetCents: Long?, consentAccepted: Boolean) {
        require(serviceType.isNotBlank()) { "Choose a service." }
        require(details.isNotBlank()) { "Describe the work you need." }
        require(consentAccepted) { "Please accept the service-sharing terms before submitting." }
        require(budgetChoice in setOf("customer_entered", "not_decided", "pricing_guidance")) { "Choose a project budget option." }
        if (budgetChoice == "customer_entered") require(budgetCents != null && budgetCents > 0L) { "Enter a valid project budget." }
        val profile = loadCustomerRequestContext()
        val phoneVerified = profile.optString("phone_verified_at").isNotBlank() &&
            profile.optString("phone_verified_number").isNotBlank() &&
            profile.optString("phone_verified_number") == profile.optString("phone")
        require(phoneVerified) { "Phone verification is required. Verify your phone number in the customer website first." }
        require(profile.optString("customer_address_verified_at").isNotBlank() &&
            profile.optString("customer_address").isNotBlank() &&
            profile.optString("customer_city").isNotBlank() &&
            profile.optString("customer_state").matches(Regex("[A-Z]{2}")) &&
            profile.optString("customer_zip_code").matches(Regex("[0-9]{5}"))) {
            "Add and verify your primary home address in My Profile before submitting a service request."
        }
        val latitude = profile.optDouble("customer_latitude", Double.NaN)
        val longitude = profile.optDouble("customer_longitude", Double.NaN)
        require(latitude.isFinite() && longitude.isFinite()) { "Your verified address is missing map coordinates. Update it in My Profile." }
        val body = JSONObject()
            .put("user_id", requireUserId())
            .put("request_type", "regular")
            .put("service_type", serviceType.trim())
            .put("property_address", profile.optString("customer_address"))
            .put("service_city", profile.optString("customer_city"))
            .put("service_state", profile.optString("customer_state"))
            .put("service_zip_code", profile.optString("customer_zip_code"))
            .put("service_latitude", latitude)
            .put("service_longitude", longitude)
            .put("description", "JOB DETAILS\\n" + details.trim())
            .put("preferred_time", preferredTime.trim().ifBlank { JSONObject.NULL })
            .put("customer_budget_cents", budgetCents ?: JSONObject.NULL)
            .put("customer_budget_choice", budgetChoice)
            .put("commercial_sharing_consent_at", java.time.Instant.now().toString())
            .put("commercial_sharing_consent_version", "2026-11-22-v1")
        request("/rest/v1/service_requests", body, "POST", validAccessToken())
    }

    fun loadCustomerRequests(): org.json.JSONArray {
        val token = requireToken()
        val id = requireUserId()
        val query = "select=id,lead_id,purchased_by,request_type,service_type,description,property_address,preferred_time,customer_budget_cents,customer_budget_choice,status,created_at,retention_kept_at&user_id=" +
            URLEncoder.encode("eq.$id", "UTF-8") + "&hidden_at=is.null&order=created_at.desc"
        return request("/rest/v1/service_requests?$query", null, "GET", token).optJSONArray("data") ?: org.json.JSONArray()
    }

    fun loadContractorLeads(): org.json.JSONArray {
        val token = requireToken()
        val query = "select=id,service_category,service_state,zip_code,description,urgency,price_cents,project_value_cents,customer_budget_choice,status,created_at,lead_type,package_services&order=created_at.desc&limit=100"
        return request("/rest/v1/leads?$query", null, "GET", token).optJSONArray("data") ?: org.json.JSONArray()
    }

    fun loadContractorPurchases(): org.json.JSONArray {
        val token = requireToken()
        val contractorId = currentContractorId()
        val query = "select=id,lead_id,price_cents,purchased_at,retention_kept_at&contractor_id=" +
            URLEncoder.encode("eq.$contractorId", "UTF-8") + "&order=purchased_at.desc&limit=100"
        val purchases = request("/rest/v1/lead_purchases?$query", null, "GET", token).optJSONArray("data") ?: org.json.JSONArray()
        // Purchased leads may no longer be visible in the available-leads query.
        // Use the purchase-authorized RPC to retrieve their service labels and safe summary fields.
        for (i in 0 until purchases.length()) {
            val purchase = purchases.optJSONObject(i) ?: continue
            val leadId = purchase.optString("lead_id")
            if (leadId.isBlank()) continue
            runCatching { getPurchasedLeadContact(leadId) }.onSuccess { lead ->
                purchase.put("service_category", lead.optString("service_category"))
                purchase.put("lead_type", lead.optString("lead_type"))
                purchase.put("zip_code", lead.optString("zip_code"))
                purchase.put("service_state", lead.optString("service_state"))
                purchase.put("urgency", lead.optString("urgency"))
                purchase.put("project_value_cents", lead.optLong("project_value_cents"))
                purchase.put("customer_budget_choice", lead.optString("customer_budget_choice"))
                purchase.put("description", lead.optString("description").ifBlank { lead.optString("work_details") })
                purchase.put("package_services", lead.optJSONArray("package_services") ?: org.json.JSONArray())
            }
        }
        return purchases
    }

    fun currentContractorId(): String {
        val token = requireToken()
        val userId = requireUserId()
        val query = "select=id&user_id=" + URLEncoder.encode("eq.$userId", "UTF-8") + "&limit=1"
        val rows = request("/rest/v1/contractors?$query", null, "GET", token).optJSONArray("data")
        if (rows == null || rows.length() == 0) throw IllegalStateException("Contractor profile not found. Contact ZELPX support.")
        return rows.getJSONObject(0).optString("id")
    }

    fun currentWalletBalanceCents(): Long {
        val token = requireToken()
        val contractorId = currentContractorId()
        val query = "select=balance_cents&contractor_id=" + URLEncoder.encode("eq.$contractorId", "UTF-8") + "&limit=1"
        val rows = request("/rest/v1/credit_wallets?$query", null, "GET", token).optJSONArray("data")
        return if (rows == null || rows.length() == 0) 0L else rows.getJSONObject(0).optLong("balance_cents")
    }

    fun contractorPurchaseEligibility(): JSONObject {
        return request("/rest/v1/rpc/contractor_lead_purchase_eligibility", JSONObject(), "POST", requireToken())
    }

    fun buyLead(leadId: String): JSONObject {
        require(leadId.isNotBlank()) { "Lead ID is missing." }
        val result = request("/rest/v1/rpc/buy_lead", JSONObject().put("p_lead_id", leadId), "POST", requireToken())
        if (!result.optBoolean("success", false)) throw IllegalStateException(result.optString("error").ifBlank { "The purchase was not confirmed by the server." })
        val warnings = mutableListOf<String>()
        try {
            val conversationId = openContractorConversation(leadId)
            val existing = request("/rest/v1/lead_messages?select=id&conversation_id=" +
                URLEncoder.encode("eq.$conversationId", "UTF-8") + "&limit=1", null, "GET", requireToken()).optJSONArray("data")
            if (existing == null || existing.length() == 0) {
                sendNativeMessage("contractor", conversationId, "I purchased your service request and am ready to discuss the project. Please message me here.")
            }
        } catch (error: Exception) {
            warnings.add("The purchase completed, but automatic chat setup needs attention.")
        }
        try {
            val emailResult = request("/functions/v1/create-customer-chat", JSONObject().put("lead_id", leadId), "POST", requireToken())
            if (!emailResult.optBoolean("success", false)) warnings.add("The customer chat email could not be confirmed.")
        } catch (error: Exception) {
            warnings.add("The customer chat email could not be sent.")
        }
        if (warnings.isNotEmpty()) result.put("chat_warning", warnings.joinToString(" "))
        return result
    }

    fun getPurchasedLeadContact(leadId: String): JSONObject {
        return request("/rest/v1/rpc/get_purchased_lead_contact",
            JSONObject().put("p_lead_id", leadId), "POST", requireToken())
    }


    fun loadNativeConversations(role: String): org.json.JSONArray {
        val token = requireToken()
        val leadIds = org.json.JSONArray()
        if (role == "customer") {
            val userId = requireUserId()
            val requests = request("/rest/v1/service_requests?select=lead_id&user_id=" +
                URLEncoder.encode("eq.$userId", "UTF-8") + "&lead_id=not.is.null&hidden_at=is.null", null, "GET", token).optJSONArray("data") ?: org.json.JSONArray()
            for (i in 0 until requests.length()) requests.optJSONObject(i)?.optString("lead_id")?.takeIf { it.isNotBlank() }?.let { leadIds.put(it) }
        } else {
            val purchases = loadContractorPurchases()
            for (i in 0 until purchases.length()) purchases.optJSONObject(i)?.optString("lead_id")?.takeIf { it.isNotBlank() }?.let { leadIds.put(it) }
        }
        val unique = (0 until leadIds.length()).map { leadIds.optString(it) }.distinct()
        val result = org.json.JSONArray()
        if (unique.isEmpty()) return result
        val inList = unique.joinToString(",")
        val conversations = request("/rest/v1/lead_conversations?select=id,lead_id&lead_id=in.(" +
            URLEncoder.encode(inList, "UTF-8") + ")", null, "GET", token).optJSONArray("data") ?: return result
        for (i in 0 until conversations.length()) {
            val conversation = conversations.optJSONObject(i) ?: continue
            val conversationId = conversation.optString("id")
            val messages = request("/rest/v1/lead_messages?select=id,message,sender_type,sender_user_id,created_at,customer_read_at,contractor_read_at&conversation_id=" +
                URLEncoder.encode("eq.$conversationId", "UTF-8") + "&order=created_at.asc&limit=200", null, "GET", token).optJSONArray("data") ?: org.json.JSONArray()
            conversation.put("messages", messages)
            result.put(conversation)
        }
        return result
    }

    fun openContractorConversation(leadId: String): String {
        val response = request("/rest/v1/rpc/get_or_create_lead_conversation", JSONObject().put("p_lead_id", leadId), "POST", requireToken())
        val value = response.optString("value")
        if (value.isNotBlank()) return value
        val data = response.optJSONArray("data")
        if (data != null && data.length() > 0) {
            val first = data.opt(0)
            if (first is JSONObject) return first.optString("id")
            if (first is String) return first
        }
        return response.optString("id").takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Could not open this conversation.")
    }

    fun sendNativeMessage(role: String, conversationId: String, message: String) {
        require(message.isNotBlank()) { "Write a message first." }
        val userId = requireUserId()
        val payload = JSONObject()
            .put("conversation_id", conversationId)
            .put("sender_type", role)
            .put("sender_user_id", userId)
            .put("message", message.trim())
        request("/rest/v1/lead_messages", payload, "POST", requireToken())
    }

    fun markNativeConversationRead(role: String, conversationId: String) {
        val function = if (role == "customer") "mark_customer_messages_read" else "mark_contractor_messages_read"
        val parameter = if (role == "customer") "p_conversation_id" else "p_conversation_id"
        request("/rest/v1/rpc/$function", JSONObject().put(parameter, conversationId), "POST", requireToken())
    }


    fun loadContractorProfile(): JSONObject {
        val token = requireToken()
        val userId = requireUserId()
        val profileRows = request("/rest/v1/profiles?select=id,full_name,phone,avatar_url,role&id=" +
            URLEncoder.encode("eq.$userId", "UTF-8") + "&limit=1", null, "GET", token).optJSONArray("data")
        val profile = profileRows?.optJSONObject(0) ?: JSONObject()
        val contractorRows = request("/rest/v1/contractors?select=*&user_id=" +
            URLEncoder.encode("eq.$userId", "UTF-8") + "&limit=1", null, "GET", token).optJSONArray("data")
        val contractor = contractorRows?.optJSONObject(0) ?: JSONObject()
        val pendingQuery = "select=id,request_type,status,requested_changes,created_at&user_id=" +
            URLEncoder.encode("eq.$userId", "UTF-8") + "&request_type=eq.company_profile&status=eq.pending&order=created_at.desc&limit=1"
        val pendingRows = request("/rest/v1/contractor_change_requests?$pendingQuery", null, "GET", token).optJSONArray("data")
        val pending = pendingRows?.optJSONObject(0)?.optJSONObject("requested_changes") ?: JSONObject()
        val result = JSONObject()
        result.put("profile", profile)
        result.put("contractor", contractor)
        result.put("pending_company_changes", pending)
        return result
    }


    fun uploadContractorAvatar(uri: Uri, context: Context): String {
        val mime = context.contentResolver.getType(uri) ?: throw IllegalStateException("Choose a JPG, PNG or WebP image.")
        val extension = when (mime.lowercase()) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> throw IllegalStateException("Choose a JPG, PNG or WebP image.")
        }
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Could not read the selected photo.")
        require(bytes.isNotEmpty() && bytes.size <= 10 * 1024 * 1024) { "Photo must be 10 MB or smaller." }
        val userId = requireUserId()
        val profileRows = request("/rest/v1/profiles?select=avatar_url&id=" + URLEncoder.encode("eq.$userId", "UTF-8"), null, "GET", validAccessToken()).optJSONArray("data")
        val oldAvatarUrl = profileRows?.optJSONObject(0)?.optString("avatar_url").orEmpty()
        val objectPath = "$userId/avatar-" + System.currentTimeMillis() + ".$extension"
        val connection = (URL("$baseUrl/storage/v1/object/profile-photos/$objectPath").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 30000
            doOutput = true
            setRequestProperty("apikey", publishableKey)
            setRequestProperty("Authorization", "Bearer " + validAccessToken())
            setRequestProperty("Content-Type", mime)
            setRequestProperty("x-upsert", "false")
        }
        try {
            connection.outputStream.use { it.write(bytes) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val body = (connection.errorStream?.bufferedReader()?.use { it.readText() }).orEmpty()
                val message = runCatching { JSONObject(body).optString("message") }.getOrDefault("")
                throw IllegalStateException(message.ifBlank { "Photo upload failed (HTTP $code)." })
            }
        } finally { connection.disconnect() }
        val publicUrl = "$baseUrl/storage/v1/object/public/profile-photos/$objectPath"
        request("/rest/v1/profiles?id=" + URLEncoder.encode("eq.$userId", "UTF-8"),
            JSONObject().put("avatar_url", publicUrl), "PATCH", validAccessToken())
        val storagePrefix = "$baseUrl/storage/v1/object/public/profile-photos/"
        if (oldAvatarUrl.startsWith(storagePrefix)) {
            val oldPath = oldAvatarUrl.removePrefix(storagePrefix).substringBefore("?")
            if (oldPath.isNotBlank() && oldPath.startsWith("$userId/")) {
                val delete = (URL("$baseUrl/storage/v1/object/profile-photos/" + oldPath).openConnection() as HttpURLConnection).apply {
                    requestMethod = "DELETE"
                    connectTimeout = 15000
                    readTimeout = 15000
                    setRequestProperty("apikey", publishableKey)
                    setRequestProperty("Authorization", "Bearer " + validAccessToken())
                }
                try { if (delete.responseCode !in 200..299) delete.errorStream?.close() } finally { delete.disconnect() }
            }
        }
        return publicUrl
    }


    fun loadContractorChangeRequests(): org.json.JSONArray {
        val userId = requireUserId()
        val query = "select=id,request_type,status,requested_changes,created_at,reviewed_at,admin_note&user_id=" +
            URLEncoder.encode("eq.$userId", "UTF-8") + "&order=created_at.desc&limit=50"
        return request("/rest/v1/contractor_change_requests?$query", null, "GET", requireToken()).optJSONArray("data") ?: org.json.JSONArray()
    }

    fun loadActiveStates(): org.json.JSONArray =
        request("/rest/v1/us_states?select=state_code,state_name&is_active=eq.true&order=state_name.asc", null, "GET", requireToken())
            .optJSONArray("data") ?: org.json.JSONArray()

    fun loadServiceCatalog(): org.json.JSONArray =
        request("/rest/v1/service_categories?select=id,name,slug,category_group&is_active=eq.true&order=name.asc", null, "GET", requireToken())
            .optJSONArray("data") ?: org.json.JSONArray()

    fun loadProfessionCatalog(): org.json.JSONArray =
        request("/rest/v1/zelpx_professions?select=id,profession_name,category_name&is_active=eq.true&order=profession_name.asc", null, "GET", requireToken())
            .optJSONArray("data") ?: org.json.JSONArray()

    fun loadContractorQualifications(state: String): org.json.JSONArray {
        val contractorId = currentContractorId()
        val query = "select=profession_id,state_code,work_role,verification_status,license_number,license_type&contractor_id=" +
            URLEncoder.encode("eq.$contractorId", "UTF-8") + "&state_code=" + URLEncoder.encode("eq.$state", "UTF-8")
        return request("/rest/v1/contractor_profession_qualifications?$query", null, "GET", requireToken()).optJSONArray("data") ?: org.json.JSONArray()
    }


    fun loadRoleEligibilityRules(state: String, workRole: String): org.json.JSONArray {
        val raw = loadProfessionEligibility(state, workRole)
        val mapped = org.json.JSONArray()
        for (i in 0 until raw.length()) {
            val item = raw.optJSONObject(i) ?: continue
            val eligibility = item.optString("eligibility_status")
            val requirement = when (eligibility) {
                "allowed_no_individual_license" -> "not_required"
                "individual_trade_credential_required" -> "required"
                "contractor_license_or_registration_required", "employer_license_and_supervision" -> if (workRole == "employee") "conditional" else "required"
                "conditional" -> "conditional"
                "local_review_required" -> "local_only"
                else -> "unverified"
            }
            item.put("requirement_status", requirement)
            if (item.optString("scope_summary").isBlank()) item.put("scope_summary", "No verified profession-specific rule is available. Do not assume this work is license-free.")
            mapped.put(item)
        }
        return mapped
    }

    fun loadPendingProfessionChange(): JSONObject? {
        val userId = requireUserId()
        val query = "select=requested_changes,created_at&user_id=" + URLEncoder.encode("eq.$userId", "UTF-8") +
            "&request_type=eq.profession_qualifications&status=eq.pending&order=created_at.desc&limit=1"
        val rows = request("/rest/v1/contractor_change_requests?$query", null, "GET", requireToken()).optJSONArray("data")
        return rows?.optJSONObject(0)?.optJSONObject("requested_changes")
    }

    fun loadAdditionalStateLicenses(): org.json.JSONArray {
        val contractorId = currentContractorId()
        val query = "select=id,state_code,license_number,license_type,review_status&contractor_id=" +
            URLEncoder.encode("eq.$contractorId", "UTF-8") + "&order=state_code.asc"
        return request("/rest/v1/contractor_state_licenses?$query", null, "GET", requireToken()).optJSONArray("data") ?: org.json.JSONArray()
    }

    fun loadProfessionEligibility(state: String, workRole: String): org.json.JSONArray {
        val query = "select=profession_id,worker_role,eligibility_status,scope_summary,license_name,licensing_authority,official_source_url,verified_on&state_code=" +
            URLEncoder.encode("eq.$state", "UTF-8") + "&worker_role=" + URLEncoder.encode("eq.$workRole", "UTF-8")
        return request("/rest/v1/state_profession_eligibility?$query", null, "GET", requireToken()).optJSONArray("data") ?: org.json.JSONArray()
    }


    fun saveContractorServiceCategoryIds(selectedIds: Set<String>) {
        val contractorId = currentContractorId()
        val existingRows = loadContractorServiceCategoryIds()
        val existing = (0 until existingRows.length()).mapNotNull { existingRows.optJSONObject(it)?.optString("category_id")?.takeIf(String::isNotBlank) }.toSet()
        val remove = existing - selectedIds
        val add = selectedIds - existing
        if (remove.isNotEmpty()) {
            val filter = "in.(" + remove.joinToString(",") + ")"
            request("/rest/v1/contractor_service_categories?contractor_id=" + URLEncoder.encode("eq.$contractorId", "UTF-8") +
                "&category_id=" + URLEncoder.encode(filter, "UTF-8"), null, "DELETE", requireToken())
        }
        if (add.isNotEmpty()) {
            add.forEach { id ->
                request("/rest/v1/contractor_service_categories", JSONObject().put("contractor_id", contractorId).put("category_id", id), "POST", requireToken())
            }
        }
    }

    fun loadContractorServiceCategoryIds(): org.json.JSONArray {
        val contractorId = currentContractorId()
        return request("/rest/v1/contractor_service_categories?select=category_id&contractor_id=" +
            URLEncoder.encode("eq.$contractorId", "UTF-8"), null, "GET", requireToken()).optJSONArray("data") ?: org.json.JSONArray()
    }


    data class ContractorLeadAccess(val selectedCategoryNames: Set<String>, val eligibleCategoryNames: Set<String>)

    fun contractorLeadCategoryAccess(): ContractorLeadAccess {
        val token = requireToken()
        val contractorBundle = loadContractorProfile()
        val contractor = contractorBundle.optJSONObject("contractor") ?: JSONObject()
        val contractorId = contractor.optString("id").ifBlank { currentContractorId() }
        val selectedRows = loadContractorServiceCategoryIds()
        val selectedIds = (0 until selectedRows.length()).mapNotNull { selectedRows.optJSONObject(it)?.optString("category_id")?.takeIf(String::isNotBlank) }.toSet()
        val additional = request("/rest/v1/contractor_state_licenses?select=state_code,review_status&contractor_id=" +
            URLEncoder.encode("eq.$contractorId", "UTF-8") + "&review_status=eq.verified", null, "GET", token).optJSONArray("data") ?: org.json.JSONArray()
        val verifiedAdditionalStates = (0 until additional.length()).mapNotNull { additional.optJSONObject(it)?.optString("state_code") }
        val states = listOf(contractor.optString("service_state"), contractor.optString("license_state"), contractor.optString("license_state_2")) +
            verifiedAdditionalStates
        val stateCodes = states.map { it.trim().uppercase() }.filter { it.matches(Regex("[A-Z]{2}")) }.distinct()
        val maps = request("/rest/v1/service_category_profession_map?select=category_id,profession_id,mapping_status&mapping_status=eq.mapped", null, "GET", token).optJSONArray("data") ?: org.json.JSONArray()
        val categories = loadServiceCatalog()
        val categoryNames = mutableMapOf<String, String>()
        for (i in 0 until categories.length()) {
            val item = categories.optJSONObject(i) ?: continue
            categoryNames[item.optString("id")] = item.optString("name")
        }
        val eligibleIds = mutableSetOf<String>()
        val professionIds = (0 until maps.length()).mapNotNull { maps.optJSONObject(it)?.optString("profession_id")?.takeIf(String::isNotBlank) }.distinct()
        if (professionIds.isNotEmpty()) {
            val inFilter = "in.(" + professionIds.joinToString(",") + ")"
            for (state in stateCodes) {
                val qualificationQuery = "select=profession_id,verification_status,work_role,state_code&contractor_id=" +
                    URLEncoder.encode("eq.$contractorId", "UTF-8") + "&state_code=" + URLEncoder.encode("eq.$state", "UTF-8")
                val qualifications = request("/rest/v1/contractor_profession_qualifications?$qualificationQuery", null, "GET", token).optJSONArray("data") ?: org.json.JSONArray()
                val rulesQuery = "select=profession_id,worker_role,eligibility_status&state_code=" +
                    URLEncoder.encode("eq.$state", "UTF-8") + "&worker_role=eq.independent&profession_id=" + URLEncoder.encode(inFilter, "UTF-8")
                val rules = request("/rest/v1/state_profession_eligibility?$rulesQuery", null, "GET", token).optJSONArray("data") ?: org.json.JSONArray()
                val verifiedQualifications = mutableSetOf<String>()
                for (i in 0 until qualifications.length()) {
                    val q = qualifications.optJSONObject(i) ?: continue
                    if (q.optString("work_role") == "independent" && q.optString("verification_status") == "verified") verifiedQualifications.add(q.optString("profession_id"))
                }
                val rulesByProfession = mutableMapOf<String, String>()
                for (i in 0 until rules.length()) {
                    val rule = rules.optJSONObject(i) ?: continue
                    rulesByProfession[rule.optString("profession_id")] = rule.optString("eligibility_status")
                }
                val legacyVerified = contractor.optBoolean("has_license") &&
                    contractor.optString("license_review_status") == "verified" &&
                    listOf(contractor.optString("license_state"), contractor.optString("license_state_2")).any { it.trim().uppercase() == state }
                val additionalVerified = (0 until additional.length()).any {
                    val item = additional.optJSONObject(it) ?: return@any false
                    item.optString("state_code").trim().uppercase() == state && item.optString("review_status") == "verified"
                }
                val companyLicenseVerified = contractor.optBoolean("has_license") && (legacyVerified || additionalVerified)
                for (i in 0 until maps.length()) {
                    val map = maps.optJSONObject(i) ?: continue
                    if (map.optString("mapping_status") != "mapped") continue
                    val professionId = map.optString("profession_id")
                    val rule = rulesByProfession[professionId]
                    val licenseFree = rule == "allowed_no_individual_license"
                    val licensedAndVerified = companyLicenseVerified && professionId in verifiedQualifications &&
                        (rule == "individual_trade_credential_required" || rule == "contractor_license_or_registration_required")
                    if (licenseFree || licensedAndVerified) eligibleIds.add(map.optString("category_id"))
                }
            }
        }
        val selectedNames = selectedIds.mapNotNull { categoryNames[it]?.lowercase() }.toSet()
        val eligibleNames = eligibleIds.mapNotNull { categoryNames[it]?.lowercase() }.toSet()
        return ContractorLeadAccess(selectedNames, eligibleNames)
    }

    fun saveContractorProfile(profile: JSONObject, contractor: JSONObject, compliance: JSONObject) {
        val token = requireToken()
        val userId = requireUserId()
        val contractorId = currentContractorId()
        val profileBody = JSONObject()
            .put("full_name", profile.optString("full_name"))
            .put("phone", profile.optString("phone"))
        request("/rest/v1/profiles?id=" + URLEncoder.encode("eq.$userId", "UTF-8"), profileBody, "PATCH", token)

        val active = JSONObject()
        val activeKeys = listOf("company_name", "email", "service_address", "service_city", "service_state",
            "service_zip_code", "service_radius_miles", "service_latitude", "service_longitude", "lead_email_notifications")
        activeKeys.forEach { key -> if (contractor.has(key)) active.put(key, contractor.opt(key)) }
        request("/rest/v1/contractors?id=" + URLEncoder.encode("eq.$contractorId", "UTF-8") +
            "&user_id=" + URLEncoder.encode("eq.$userId", "UTF-8"), active, "PATCH", token)

        request("/rest/v1/rpc/submit_contractor_change_request",
            JSONObject().put("p_type", "company_profile").put("p_changes", compliance), "POST", token)
    }

    fun saveContractorServiceRadius(radiusMiles: Int) {
        require(radiusMiles in listOf(10, 25, 50, 100, 150, 250)) { "Choose a valid service radius." }
        val token = requireToken()
        val userId = requireUserId()
        val contractorId = currentContractorId()
        request("/rest/v1/contractors?id=" + URLEncoder.encode("eq.$contractorId", "UTF-8") +
            "&user_id=" + URLEncoder.encode("eq.$userId", "UTF-8"),
            JSONObject().put("service_radius_miles", radiusMiles), "PATCH", token)
    }

    fun submitProfessionQualifications(state: String, workRole: String, items: org.json.JSONArray) {
        request("/rest/v1/rpc/submit_contractor_change_request",
            JSONObject().put("p_type", "profession_qualifications")
                .put("p_changes", JSONObject().put("state_code", state).put("work_role", workRole).put("items", items)),
            "POST", requireToken())
    }


    fun lookupUsZip(zip: String): JSONObject {
        require(zip.matches(Regex("[0-9]{5}"))) { "Enter a valid 5-digit ZIP code." }
        val connection = (URL("https://api.zippopotam.us/us/$zip").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 12000
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("ZIP code not found. Enter city and state manually.")
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val response = JSONObject(body)
            val places = response.optJSONArray("places") ?: org.json.JSONArray()
            val place = places.optJSONObject(0) ?: throw IllegalStateException("No city found for this ZIP code.")
            return JSONObject()
                .put("city", place.optString("place name"))
                .put("state", place.optString("state abbreviation"))
                .put("latitude", place.optString("latitude").toDoubleOrNull())
                .put("longitude", place.optString("longitude").toDoubleOrNull())
        } finally { connection.disconnect() }
    }

    fun verifyContractorAddress(address: String, city: String, state: String, zip: String): JSONObject {
        val token = requireToken()
        return request("/functions/v1/verify-service-address",
            JSONObject().put("purpose", "contractor_profile").put("address", address)
                .put("city", city).put("state", state).put("zip", zip), "POST", token)
    }

    fun createCreditCheckoutSession(amountCents: Long): JSONObject {
        require(amountCents in 1000L..1000000L) { "Enter an amount from $10 to $10,000." }
        return request("/functions/v1/create-checkout-session",
            JSONObject().put("amount_cents", amountCents), "POST", validAccessToken())
    }

    private fun requireToken(): String = currentAccessToken()?.takeIf { it.isNotBlank() }
        ?: throw IllegalStateException("Please sign in again.")

    private fun requireUserId(): String = currentUserId()?.takeIf { it.isNotBlank() }
        ?: throw IllegalStateException("Please sign in again.")

    @Synchronized fun signOut() {
        val token = currentAccessToken()
        if (!token.isNullOrBlank()) runCatching { request("/auth/v1/logout", null, "POST", token) }
        prefs.edit().clear().apply()
    }

    private fun saveSession(json: JSONObject): AuthResult {
        val user = json.optJSONObject("user") ?: throw IllegalStateException("Supabase did not return a user.")
        val access = json.optString("access_token")
        val refresh = json.optString("refresh_token")
        val id = user.optString("id")
        if (access.isBlank() || refresh.isBlank() || id.isBlank()) throw IllegalStateException("Supabase returned an incomplete sign-in session.")
        val email = user.optString("email").takeIf { it.isNotBlank() }
        prefs.edit().putString("access_token", access).putString("refresh_token", refresh)
            .putString("user_id", id).putString("email", email).apply()
        return AuthResult(access, refresh, id, email)
    }


    private fun requestPatch(path: String, body: JSONObject?, bearer: String?): JSONObject {
        val client = okhttp3.OkHttpClient.Builder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val requestBody = (body ?: JSONObject()).toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = okhttp3.Request.Builder()
            .url(baseUrl + path)
            .header("apikey", publishableKey)
            .header("Accept", "application/json")
            .header("Authorization", "Bearer " + (bearer ?: publishableKey))
            .patch(requestBody)
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = runCatching {
                    val error = JSONObject(text)
                    error.optString("msg").ifBlank { error.optString("message").ifBlank { error.optString("error_description") } }
                }.getOrNull().orEmpty()
                throw IllegalStateException(message.ifBlank { "ZELPX request failed (HTTP ${response.code})." })
            }
            if (text.isBlank()) return JSONObject()
            val trimmed = text.trimStart()
            return when {
                trimmed.startsWith("[") -> JSONObject().put("data", org.json.JSONArray(text))
                trimmed.startsWith("{") -> JSONObject(text)
                else -> JSONObject().put("value", text.trim().trim('"'))
            }
        }
    }

    private fun request(path: String, body: JSONObject?, method: String, bearer: String? = null): JSONObject {
        if (method == "PATCH") return requestPatch(path, body, bearer)
        val connection = (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("apikey", publishableKey)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer " + (bearer ?: publishableKey))
            if (body != null) { doOutput = true; setRequestProperty("Content-Type", "application/json") }
        }
        try {
            if (body != null) OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val message = runCatching {
                    val error = JSONObject(text)
                    error.optString("msg").ifBlank { error.optString("message").ifBlank { error.optString("error_description") } }
                }.getOrNull().orEmpty()
                throw IllegalStateException(message.ifBlank { "ZELPX request failed (HTTP $code)." })
            }
            if (text.isBlank()) return JSONObject()
            val trimmed = text.trimStart()
            return when {
                trimmed.startsWith("[") -> JSONObject().put("data", org.json.JSONArray(text))
                trimmed.startsWith("{") -> JSONObject(text)
                else -> JSONObject().put("value", text.trim().trim('"'))
            }
        } finally { connection.disconnect() }
    }
}

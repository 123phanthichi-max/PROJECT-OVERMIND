package ai.overmind.app

import android.content.Context
import java.util.UUID

data class AgentStage(
    val id: String,
    val agent: String,
    val title: String,
    val status: StageStatus,
    val detail: String,
    val output: String = ""
)

enum class StageStatus {
    WAITING,
    RUNNING,
    COMPLETED,
    FAILED
}

data class MissionOutcome(
    val missionId: String,
    val mission: String,
    val plan: String,
    val research: String,
    val build: String,
    val review: String,
    val finalOutput: String
)

/**
 * Coordinates role-based agent turns through the user's configured API provider.
 *
 * Each role can use its own provider, model ID, and locally stored provider key.
 * Calls are sequential so each role can consume the previous role's output.
 */
object AgentOrchestrator {
    suspend fun runMission(
        context: Context,
        mission: String,
        onStageChanged: (AgentStage) -> Unit
    ): MissionOutcome {
        require(mission.isNotBlank()) { "Hãy nhập nhiệm vụ trước khi khởi chạy." }

        val missionId = UUID.randomUUID().toString()
        val cleanMission = mission.trim().take(12000)
        val configurationIssues = AgentRouteStore.validate(context)
        require(configurationIssues.isEmpty()) {
            "Cấu hình Agent chưa hoàn tất:\n" + configurationIssues.joinToString("\n")
        }

        suspend fun runRole(
            id: String,
            agent: String,
            title: String,
            routeRole: String,
            systemPrompt: String,
            userPrompt: String
        ): String {
            val route = AgentRouteStore.get(context, routeRole)
            val providerLabel = ApiProviders.byId(route.providerId).label
            onStageChanged(
                AgentStage(
                    id, agent, title, StageStatus.RUNNING,
                    "Đang gọi $providerLabel · ${route.model}..."
                )
            )
            return try {
                ApiCompatibleClient.chat(
                    context = context,
                    history = listOf("user" to userPrompt.take(14000)),
                    systemPrompt = systemPrompt,
                    route = route
                ).take(12000).also { output ->
                    onStageChanged(
                        AgentStage(id, agent, title, StageStatus.COMPLETED, "Hoàn tất lượt xử lý.", output)
                    )
                }
            } catch (error: Exception) {
                onStageChanged(
                    AgentStage(
                        id,
                        agent,
                        title,
                        StageStatus.FAILED,
                        error.message ?: "Không thể gọi model."
                    )
                )
                throw IllegalStateException("$agent thất bại: ${error.message ?: "Lỗi API"}", error)
            }
        }

        val plan = runRole(
            id = "commander_plan",
            agent = "Commander",
            title = "Phân tích và lập kế hoạch",
            routeRole = "commander",
            systemPrompt = """
                Bạn là Commander, điều phối viên của PROJECT-OVERMIND.
                Phân tích nhiệm vụ, xác định mục tiêu, chia thành các bước nhỏ,
                nêu giả định và tiêu chí hoàn thành. Không tuyên bố đã thực thi
                công cụ, truy cập tệp hay kiểm tra Internet nếu chưa có công cụ đó.
                Trả lời bằng tiếng Việt, có cấu trúc rõ ràng và ngắn gọn.
            """.trimIndent(),
            userPrompt = "NHIỆM VỤ:\n$cleanMission\n\nHãy tạo kế hoạch điều phối cho nhóm agent."
        )

        val research = runRole(
            id = "researcher",
            agent = "Researcher",
            title = "Nghiên cứu và phân tích",
            routeRole = "researcher",
            systemPrompt = """
                Bạn là Researcher trong nhóm PROJECT-OVERMIND.
                Phân tích vấn đề dựa trên thông tin có trong yêu cầu và kế hoạch.
                Phân biệt rõ dữ kiện, suy luận và điều chưa biết. Không bịa nguồn,
                số liệu, kết quả tìm kiếm hoặc hành động bên ngoài. Nếu thiếu dữ liệu,
                nêu rõ giả định và câu hỏi cần xác minh. Trả lời bằng tiếng Việt.
            """.trimIndent(),
            userPrompt = """
                NHIỆM VỤ:
                $cleanMission

                KẾ HOẠCH CỦA COMMANDER:
                $plan

                Hãy cung cấp phân tích, các lựa chọn và rủi ro liên quan cho Builder.
            """.trimIndent()
        )

        val build = runRole(
            id = "builder",
            agent = "Builder",
            title = "Tạo phương án thực hiện",
            routeRole = "builder",
            systemPrompt = """
                Bạn là Builder trong nhóm PROJECT-OVERMIND.
                Tạo đầu ra thực tế nhất theo nhiệm vụ: thiết kế, mã nguồn, quy trình
                hoặc bản kế hoạch triển khai. Tuân theo giới hạn và dữ liệu đã cho.
                Không nói rằng bạn đã sửa repo, chạy lệnh, triển khai máy chủ hoặc
                tạo tệp nếu không có công cụ tương ứng. Ghi rõ những gì cần làm tiếp.
                Trả lời bằng tiếng Việt.
            """.trimIndent(),
            userPrompt = """
                NHIỆM VỤ:
                $cleanMission

                KẾ HOẠCH:
                $plan

                PHÂN TÍCH CỦA RESEARCHER:
                $research

                Hãy tạo bản thực hiện/đầu ra đầu tiên cho nhiệm vụ.
            """.trimIndent()
        )

        val review = runRole(
            id = "critic",
            agent = "critic",
            title = "Phản biện và kiểm tra",
            routeRole = "critic",
            systemPrompt = """
                Bạn là Critic, reviewer độc lập của PROJECT-OVERMIND.
                Tìm lỗi logic, điểm thiếu, giả định yếu, rủi ro bảo mật và cách kiểm chứng.
                Không chỉ trích chung chung. Đưa ra sửa đổi cụ thể và phân loại
                vấn đề nghiêm trọng / nên cải thiện / tùy chọn. Không tuyên bố đã
                chạy test hay xác minh điều gì nếu chưa có công cụ. Trả lời tiếng Việt.
            """.trimIndent(),
            userPrompt = """
                NHIỆM VỤ:
                $cleanMission

                KẾ HOẠCH CỦA COMMANDER:
                $plan

                PHÂN TÍCH CỦA RESEARCHER:
                $research

                ĐẦU RA CỦA BUILDER:
                $build

                Hãy review toàn bộ chuỗi lập kế hoạch, phân tích và phương án thực hiện.
                Chỉ ra mâu thuẫn giữa các agent, điểm thiếu và đề xuất chỉnh sửa cụ thể.
            """.trimIndent()
        )

        val finalOutput = buildString {
            appendLine("## Kết quả điều phối")
            appendLine()
            appendLine("### Kế hoạch của Commander")
            appendLine(plan)
            appendLine()
            appendLine("### Phân tích của Researcher")
            appendLine(research)
            appendLine()
            appendLine("### Đầu ra của Builder")
            appendLine(build)
            appendLine()
            appendLine("### Phản biện của Critic")
            appendLine(review)
            appendLine()
            appendLine("### Ghi chú")
            append("Đây là kết quả của 4 lượt gọi API tuần tự. Mỗi vai trò có thể dùng model và nhà cung cấp riêng. Các agent chưa có quyền tự chạy terminal, duyệt web hoặc sửa tệp trong phiên bản này.")
        }

        return MissionOutcome(
            missionId = missionId,
            mission = cleanMission,
            plan = plan,
            research = research,
            build = build,
            review = review,
            finalOutput = finalOutput
        )
    }
}

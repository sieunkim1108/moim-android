package com.moim.app.feature.auth.domain.model

/**
 * 학부 → 학과/전공 목록.
 * TODO: Stitch 디자인에 있던 예시 목록이라, 숙명여대 실제 학부·전공 목록으로 바꿔야 한다.
 */
object Departments {
    val byCollege: Map<String, List<String>> = linkedMapOf(
            "문과대학" to listOf(
                "한국어문학부",
                "역사문화학과",
                "프랑스언어·문화학과",
                "중어중문학부",
                "독일언어·문화학과",
                "일본학과",
                "문헌정보학과",
                "문화관광학전공",
                "르꼬르동블루외식경영전공",
                "교육학부",
            ),
            "이과대학" to listOf(
                "화학과",
                "생명시스템학부",
                "수학과",
                "통계학과",
                "체육교육과",
                "무용과",
            ),
            "공과대학" to listOf(
                "화공생명공학부",
                "인공지능공학부",
                "지능형전자시스템학부",
                "신소재물리학부",
                "컴퓨터과학전공",
                "데이터사이언스전공",
                "기계시스템학부",
                "첨단공학부",
            ),
            "생활과학대학" to listOf(
                "가족자원경영학과",
                "아동복지학부",
                "의류학과",
                "식품영양학과",
            ),
            "사회과학대학" to listOf(
                "정치외교학과",
                "행정학과",
                "홍보광고학과",
                "소비자경제학과",
                "사회심리학과",
            ),
            "법과대학" to listOf("법학부"),
            "경상대학" to listOf("경제학부", "경영학부"),
            "음악대학" to listOf("피아노과", "관현악과", "성악과", "작곡과"),
            "약학대학" to listOf("약학부"),
            "미술대학" to listOf(
                "시각·영상디자인과",
                "산업디자인과",
                "환경디자인과",
                "공예과",
                "회화과",
            ),
            "순헌칼리지" to listOf("자유전공학부"),
            "한류국제대학" to listOf("융합국제학부", "한류국제학부"),
            "글로벌서비스학부" to listOf("글로벌협력전공", "앙트러프러너십전공"),
            "영어영문학부" to listOf("영어영문학전공", "테슬(TESL)전공"),
            "미디어학부" to listOf("미디어학부"),
        )

    val colleges: List<String> get() = byCollege.keys.toList()

    fun majorsOf(college: String?): List<String> = byCollege[college].orEmpty()
}

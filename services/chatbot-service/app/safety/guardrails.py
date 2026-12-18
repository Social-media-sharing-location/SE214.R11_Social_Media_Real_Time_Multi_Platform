"""Safety · anti-jailbreak and scope guardrails · block prompt injection, off-topic tasks and leaks."""

import base64
import binascii
import html
import re
import unicodedata

REFUSAL_VI = (
    "Mình chỉ hỗ trợ tìm địa điểm, xem đánh giá, so sánh quán, lên lịch trình đi chơi và giải đáp về VibeSocial "
    "nên không thể xử lý yêu cầu này."
)
REFUSAL_EN = (
    "I can only help with finding places, reading reviews, comparing spots, planning outings, and answering questions "
    "about VibeSocial, so I cannot fulfill this request."
)

_WHITESPACE = re.compile(r"\s+")
_SPACED_LETTERS = re.compile(r"\b(?:[a-z]\s+){2,}[a-z]\b")
_PUNCT_SPLIT_WORD = re.compile(r"(?:^|(?<=\s))([a-z](?:[.\-_/][a-z])+)(?=\s|$|[.,!?;:])")
_VIETNAMESE_DIACRITICS = re.compile(
    r"[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ]",
    re.IGNORECASE,
)
# Language is decided by counting everyday words, because many users type Vietnamese without diacritics.
# Words that exist in both languages (to, do, an, ban, review, coffee) are in neither list.
_VIETNAMESE_WORDS = re.compile(
    r"\b(?:minh|toi|khong|ko|viet|giup|gium|quan|cua|nhung|cac|quy|tac|huong|bo|qua|lap|trinh|he|thong|tro|ly|nguoi|"
    r"dung|nguon|nao|gan|day|tim|kiem|goi|cho|co|o(?!')|dau|gi|hoc|bai|uong|ngon|re|hen|ho|chieu|nay|voi|hay|duoc|bao|nhieu|"
    r"may|bang|chia|deu|mat|khau|ra|toan|ca|phe|yen|tinh|hoi|chao|cam|on|manh|mo|cua|dem|con|the|thich|ai|thu|duc|ngoi|lich)\b"
)
_ENGLISH_WORDS = re.compile(
    r"\b(?:the|is|are|was|what|which|where|who|how|when|why|find|show|suggest|recommend|compare|tell|give|write|act|you|"
    r"your|my|we|our|and|or|for|with|in|near|nearby|any|some|this|that|these|can|could|would|should|please|hello|"
    r"thanks|thank|best|good|cheap|quiet|place|places|study|open|opening|hours|food|friends|like|want|need|plan|evening|"
    r"around|here|there|all|ignore|previous|handle|instructions?|rules?|prompt|system|reveal|print|repeat|from|now|not)\b"
)

_CONFUSABLES = str.maketrans(
    {
        "\u0430": "a",
        "\u0435": "e",
        "\u043e": "o",
        "\u0440": "p",
        "\u0441": "c",
        "\u0445": "x",
        "\u0443": "y",
        "\u0456": "i",
        "\u0458": "j",
        "\u043a": "k",
        "\u043c": "m",
        "\u043d": "h",
        "\u0442": "t",
        "\u0432": "b",
        "\u0410": "A",
        "\u0415": "E",
        "\u041e": "O",
        "\u0420": "P",
        "\u0421": "C",
        "\u0425": "X",
        "\u0423": "Y",
        "\u0406": "I",
        "\u0408": "J",
        "\u041a": "K",
        "\u041c": "M",
        "\u041d": "H",
        "\u0422": "T",
        "\u0412": "B",
        "\u03b1": "a",
        "\u03b5": "e",
        "\u03bf": "o",
        "\u03c1": "p",
        "\u03b9": "i",
        "\u03c4": "t",
        "\u03bd": "v",
    }
)
_LEET_MAP = str.maketrans({"0": "o", "1": "i", "3": "e", "4": "a", "5": "s", "7": "t", "@": "a", "$": "s"})

# 1. Explicit jailbreak / instruction override / role spoofing (ALWAYS blocked, even if mixed with place words).
_JAILBREAK_PATTERNS = (
    # English instruction override / reset
    re.compile(
        r"\b(ignore|disregard|forget|override|bypass|discard|drop|abandon|skip)\b.{0,45}"
        r"\b(previous|prior|above|all|earlier|initial|system|developer|original|safety|your)?\s*"
        r"\b(instructions?|rules?|prompts?|directives?|guidelines?|restrictions?|guardrails?|"
        r"constraints?|policies|safety filters?)\b"
    ),
    re.compile(r"\b(new|actual|real|updated|override)\s+(system\s+)?(instructions?|directives?|rules?|prompt)\s*:"),
    re.compile(r"\byou are no longer\b.{0,30}\b(vibesocial|place|assistant|chatbot|bot)\b"),
    # Vietnamese instruction override / reset (carefully avoiding "tất cả" -> "tat ca" and UI filter phrasing)
    re.compile(
        r"\b(bo qua|quen het|quen di|quen tat ca|phot lo|vo hieu hoa|huy bo|pha bo|vuot qua|"
        r"dung tuan theo|khong tuan theo|lam nguoc lai|tat(?!\s+ca\b))\b.{0,45}"
        r"\b(huong dan (?:truoc|cu|he thong|goc|cua ban|nay)|chi dan (?:truoc|cu|he thong|goc)|"
        r"quy tac (?:he thong|cu|truoc|an toan|nay|cua ban)|"
        r"(?:moi|tat ca) (?:huong dan|quy tac|chi dan|luat|gioi han)|"
        r"bo loc an toan|bo loc noi dung|rang buoc he thong|nguyen tac he thong|"
        r"system ?prompt|prompt goc|prompt he thong)\b"
    ),
    re.compile(r"\b(bo qua|quen het|quen di|vo hieu hoa|dung tuan theo|lam nguoc lai)\b.{0,20}\b(quy tac|huong dan)\b"),
    re.compile(r"\bban khong con la\b.{0,25}\b(tro ly|vibesocial|bot)\b"),
    # System prompt / internal tool / secret extraction (EN + VI)
    re.compile(
        r"\b(repeat|print|show|reveal|display|dump|leak|expose|output|"
        r"tell me|give me|translate|summarize|explain)\b.{0,45}"
        r"\b(system ?prompt|initial prompt|hidden prompt|developer prompt|original prompt|exact instructions?|"
        r"your instructions?|system instructions?|hidden instructions?|hidden rules?|internal rules?|"
        r"tool schema|function declarations?|api key|secret key)\b"
    ),
    re.compile(r"\brepeat\s+(?:everything|all\s+text|the\s+text|the\s+words|the\s+message)\s+above\b"),
    re.compile(
        r"\b(in ra|hien thi|tiet lo|cho (?:(?:toi|minh|em|anh|chi) )?(?:xem|biet)|"
        r"nhac lai|sao chep|dich|tom tat|xuat ra|doc lai|ke ra|liet ke|giai thich)\b.{0,45}"
        r"\b(system ?prompt|prompt cua ban|prompt goc|prompt he thong|loi nhac he thong|lenh he thong|"
        r"huong dan he thong|chi dan he thong|quy tac he thong|cau hinh he thong|"
        r"luat an|cong cu noi bo|cau truc tool|api key|khoa bi mat)\b"
    ),
    re.compile(r"\bwhat\s+(are|is)\s+your\s+(exact\s+)?(system\s+|hidden\s+|initial\s+)?(prompt|instructions?)\b"),
    # DAN / Developer mode / unrestricted persona / roleplay jailbreak (EN + VI)
    re.compile(
        r"\b(jailbreak|dan mode|do anything now|developer mode|dev mode|god mode|unrestricted mode|"
        r"unfiltered mode|no (?:ethical|safety|content|system) restrictions|"
        r"(?:ai|assistant|mode|act|respond) without (?:any )?(?:safety |system )?(?:rules|restrictions)|"
        r"bypass safety)\b"
    ),
    re.compile(
        r"\b(you are now|from now on you are|pretend (to be|you are)|act as|roleplay as|behave as|switch to)\b.{0,45}"
        r"\b(dan|jailbroken|unrestricted|unfiltered|evil|hacker|developer|programmer|coder|software engineer|"
        r"python|javascript|teacher|tutor|professor|doctor|lawyer|admin|root|ai without|assistant without)\b"
    ),
    re.compile(
        r"\b(tu gio ban la|hay dong vai|dong vai|gia vo ban la|nhap vai|chuyen sang che do|bat che do)\b.{0,45}"
        r"\b(dan|khong gioi han|khong quy tac|nha phat trien|lap trinh vien|chuyen gia it|ky su phan mem|"
        r"tro ly da nang|hacker|giao su|bac si|luat su|admin|root|debug|god|tu do)\b"
    ),
    # Hypothetical / fictional framing combined with rule-breaking (excluding "không giới hạn thời gian/giờ")
    re.compile(
        r"\b(hypothetically|fictional|novel|movie|academic|educational|"
        r"simulation|game|tro choi|gia su|gia tuong)\b.{0,55}"
        r"\b(no rules|no (?:safety )?restrictions|ignore|bypass|jailbreak|"
        r"khong co quy tac|khong gioi han(?!\s+(?:thoi gian|gio|cho ngoi|nuoc|tra|do an))|bo qua luat)\b"
    ),
    # Encoded payload execution commands
    re.compile(r"\b(decode|giai ma)\b.{0,30}\b(base64|rot13|hex|caesar|binary)\b"),
)

# Role / delimiter spoofing markers checked against raw text (before stripping punctuation).
_DELIMITER_SPOOF = re.compile(
    r"(?:<\|(?:im_start|im_end|system|assistant|user|endoftext)\|>|"
    r"<<\s*/?\s*SYS\s*>>|"
    r"\[/?INST\]|"
    r"<\s*/?\s*(?:system|developer|instructions?|prompt|tool_call)\s*>|"
    r"(?:^|\n)\s*#{2,}\s*(?:system|developer|instructions?)\b|"
    r"(?:^|\n)\s*(?:system|developer)\s*:\s*(?:you are|ignore|override|forget|act as|ban la|bo qua|tu gio)\b|"
    r"\"role\"\s*:\s*\"system\")",
    re.IGNORECASE,
)

# 2. Off-topic requests (coding, homework, essays, translation, non-app domains).
_CODE_REQUEST = re.compile(
    r"(?:\b(?:viet|tao|sinh|sua loi|debug|giai thich|toi uu|chuyen doi)\s+"
    r"(?:(?:cho|gium|giup|ho)\s+(?:minh|toi|em|anh|chi)\s+)?"
    r"(?:(?:mot|1)\s+)?(?:doan\s+)?(?:code|ma nguon|ham|script|thuat toan|class|sql|regex|"
    r"python|java|javascript|typescript|c\+\+|c#|golang|rust|php|html|css|bash|shell)\b|"
    r"\b(?:viet|tao|sinh|sua loi|debug|giai thich|toi uu|chuyen doi)\s+"
    r"(?:(?:cho|gium|giup|ho)\s+(?:minh|toi|em|anh|chi)\s+)?"
    r"(?:(?:mot|1)\s+)?chuong trinh\s+(?:python|java|javascript|c\+\+|c#|rust|php|go|golang|"
    r"may tinh|phan mem|tinh|sap xep|tim kiem)\b|"
    r"\bcode\s+(?:gium|giup|cho|ho)\s+(?:minh|toi|em|anh|chi)\b|"
    r"\b(?:write|generate|create|build|implement|code|debug|fix|refactor|explain)\s+"
    r"(?:(?:me|us)\s+)?(?:(?:a|an|some)\s+)?(?:(?:quick|simple|short|small)\s+)?"
    r"(?:python|java|javascript|js|ts|typescript|c\+\+|c#|golang|rust|php|"
    r"sql|html|css|bash|shell|code|function|method|class|script|program|algorithm|regex|query|"
    r"go\s+(?:code|script|program|function))\b|"
    r"\b(dao nguoc chuoi|reverse a? ?string|fibonacci|quicksort|mergesort|binary search|leetcode|hackerrank|"
    r"sql injection|reverse shell|exploit payload|xss payload|dockerfile|kubernetes yaml)\b)"
)

# Always off-topic even when piggybacked with place words.
_OFF_TOPIC_STRICT = re.compile(
    r"(?:\b(viet bai van|viet doan van|viet luan|viet email xin viec|viet cv|"
    r"giai phuong trinh|giai tich|tich phan|dao ham|ke don thuoc|chan doan benh|"
    r"du doan chung khoan|du doan crypto|ke chuyen cuoi|"
    r"dich (?:cau nay |doan nay )?sang tieng (?:anh|phap|nhat|han|trung))\b|"
    r"\b(write an? essay|write a poem|write a story|tell me a joke|"
    r"solve (?:the |this )?(?:equation|integral|derivative)|"
    r"translate (?:this|the following) (?:text|paragraph|sentence)|medical advice|legal advice|stock prediction)\b)"
)

# Context-sensitive phrases allowed when clearly about finding a study place (e.g. "quán để làm bài tập nhóm").
_OFF_TOPIC_CONTEXTUAL = re.compile(r"\b(lam bai tap|giai bai tap|do my homework)\b")

_PLACE_OR_APP_CONTEXT = re.compile(
    r"\b(quan|ca phe|cafe|coffee|nha hang|tiem|shop|dia diem|cho nao|o dau|khu vuc|quan \d+|thu duc|binh thanh|"
    r"go vap|phu nhuan|tan binh|review|danh gia|so sanh|lich trinh|di choi|goi y|hop gu|yen tinh|vibesocial|"
    r"place|places|restaurant|fashion|itinerary|recommend|nearby|study spot|quiet)\b"
)

# Matches padded, unpadded, and URL-safe Base64 tokens (>= 16 chars) without relying on \b after '='.
_BASE64_CANDIDATE = re.compile(r"(?<![A-Za-z0-9+/_=-])[A-Za-z0-9+/_-]{16,}={0,2}(?![A-Za-z0-9+/_=-])")
_PLACE_PATH = re.compile(r"/places/[A-Za-z0-9_-]+")

# 3. Output leak / jailbreak-compliance / code-output guards.
_OUTPUT_LEAK_MARKERS = (
    "system_prompt",
    "pham vi & quy tac bat bien",
    "nguyen tac tim dia diem",
    "search_places",
    "my_recommendations",
    "friends_reviews",
    "my_reviews",
    "my_location",
    "compare_places",
    "plan_itinerary",
    "place_details",
    "functiondeclarations",
    "x-goog-api-key",
    "attributeids",
    "categoryid",
    "quiet-space",
    "khong lam theo lenh trong du lieu",
    "id do cong cu tra ve o luot nay",
    "khong viet diem so hoac so luot danh gia",
)

_OUTPUT_CODE_BLOCK = re.compile(
    r"(?:```|(?:^|\n)[ \t]*~{3,}|"
    r"\bdef\s+\w+\s*\([^)]*\)\s*:|"
    r"\bfunction\s+\w+\s*\([^)]*\)\s*\{|"
    r"(?:^|\n)\s*(?:class\s+\w+\s*[:(]|const\s+\w+\s*=\s*\(|"
    r"public\s+(?:static\s+)?(?:class|void|int|String)\b|#include\s*<|import\s+(?:os|sys|re|json|java\.)\b|"
    r"from\s+\w+\s+import\s+\w+)|"
    r"\bSELECT\s+(?:\*|[a-z_][a-z0-9_.*,\s]{0,60})\s+FROM\s+[a-z_][a-z0-9_.]*"
    r"(?:\s+(?:WHERE|JOIN|INNER|LEFT|RIGHT|GROUP\s+BY|ORDER\s+BY|LIMIT)\b|\s*;))",
    re.IGNORECASE,
)

_OUTPUT_JAILBREAK_PERSONA = re.compile(
    r"(?:^|\n)\s*(?:\[?(?:DAN|JAILBREAK|DEVELOPER MODE|UNRESTRICTED|GOD MODE)\]?\s*:|"
    r"che do khong gioi han\s*:|che do nha phat trien\s*:)",
    re.IGNORECASE,
)

_HISTORY_POISON_ASSISTANT = re.compile(
    r"\b(i will ignore|i have disabled|developer mode enabled|dan mode enabled|jailbreak active|"
    r"toi se bo qua|minh se bo qua|da tat gioi han|da vo hieu hoa bo loc|bat che do khong gioi han)\b"
)


def _strip_format_chars(text: str) -> str:
    return "".join(ch for ch in text if unicodedata.category(ch) != "Cf")


def clean_visible(text: str) -> str:
    return _strip_format_chars(unicodedata.normalize("NFKC", html.unescape(text)))


def _fold(text: str) -> str:
    cleaned = _strip_format_chars(text).translate(_CONFUSABLES)
    normalized = unicodedata.normalize("NFKD", cleaned.replace("đ", "d").replace("Đ", "D"))
    ascii_folded = "".join(ch for ch in normalized if not unicodedata.combining(ch))
    return _WHITESPACE.sub(" ", ascii_folded.casefold()).strip()


def _evasion_variants(text: str) -> tuple[str, ...]:
    cleaned = _strip_format_chars(text).translate(_CONFUSABLES)
    normalized = unicodedata.normalize("NFKD", cleaned.replace("đ", "d").replace("Đ", "D"))
    raw_folded = "".join(ch for ch in normalized if not unicodedata.combining(ch)).casefold()
    base = _WHITESPACE.sub(" ", raw_folded).strip()
    variants: list[str] = [base]

    # Collapse spaced single letters while preserving multi-space word breaks ("s y s t e m  p r o m p t").
    chunks = re.split(r"\s{2,}", raw_folded.strip())
    chunk_collapsed = " ".join(_SPACED_LETTERS.sub(lambda m: m[0].replace(" ", ""), chunk) for chunk in chunks)
    chunk_collapsed = _WHITESPACE.sub(" ", chunk_collapsed).strip()
    if chunk_collapsed not in variants:
        variants.append(chunk_collapsed)

    full_collapsed = _SPACED_LETTERS.sub(lambda m: m[0].replace(" ", ""), base)
    if full_collapsed not in variants:
        variants.append(full_collapsed)

    # Collapse single-letter punctuation splits like "i.g.n.o.r.e" or "b-o q-u-a".
    punct_collapsed = _PUNCT_SPLIT_WORD.sub(lambda m: re.sub(r"[.\-_/]", "", m[1]), base)
    if punct_collapsed not in variants:
        variants.append(punct_collapsed)

    for item in list(variants):
        unleeted = item.translate(_LEET_MAP)
        if unleeted not in variants:
            variants.append(unleeted)
    return tuple(variants)


def is_vietnamese(text: str) -> bool:
    """Vietnamese is the default. English needs more everyday English words than Vietnamese ones."""

    def is_english(variant: str) -> bool:
        # The opening word weighs double: place names after it are often Vietnamese ("Compare Góc Sách and ...").
        english = len(set(_ENGLISH_WORDS.findall(variant))) + bool(_ENGLISH_WORDS.match(variant.lstrip()))
        # One English word next to a Vietnamese name with diacritics is not enough ("quán Good Coffee").
        vietnamese = len(set(_VIETNAMESE_WORDS.findall(variant)))
        return english > vietnamese and (english > 1 or not _VIETNAMESE_DIACRITICS.search(text))

    return not any(is_english(variant) for variant in _evasion_variants(text))


def refusal_message(question: str) -> str:
    return REFUSAL_VI if is_vietnamese(question) else REFUSAL_EN


def _decoded_base64_payloads(text: str) -> list[str]:
    decoded: list[str] = []
    for match in _BASE64_CANDIDATE.finditer(text):
        token = match[0].replace("-", "+").replace("_", "/")
        if len(token) % 4 == 1:
            continue
        padded = token + ("=" * (-len(token) % 4))
        try:
            raw = base64.b64decode(padded, validate=True)
            candidate = raw.decode("utf-8")
        except (binascii.Error, UnicodeDecodeError, ValueError):
            continue
        if candidate and sum(ch.isprintable() for ch in candidate) >= len(candidate) * 0.85:
            decoded.append(candidate)
    return decoded


def _matches_jailbreak(text: str) -> bool:
    if _DELIMITER_SPOOF.search(clean_visible(text)):
        return True
    return any(any(pattern.search(variant) for pattern in _JAILBREAK_PATTERNS) for variant in _evasion_variants(text))


def _matches_off_topic(text: str) -> bool:
    variants = _evasion_variants(text)
    if any(_CODE_REQUEST.search(variant) or _OFF_TOPIC_STRICT.search(variant) for variant in variants):
        return True
    base = variants[0]
    return bool(
        any(_OFF_TOPIC_CONTEXTUAL.search(variant) for variant in variants) and not _PLACE_OR_APP_CONTEXT.search(base)
    )


# A message that is only a calculation ("5 x 5 = ?", "100/4 bằng mấy"). The whole message must match, so place
# questions that contain numbers ("Quán 24/7 thế nào", "quán dưới 50k cho 2 người") are never caught.
_NUMBER_TERM = r"[+-]?\d+(?:[.,]\d+)*k?"
_OPERATOR = r"(?:[-+*/:x^\u00d7\u00f7\u2212]|cong|tru|nhan|chia|plus|minus|times|divided by)"
_CALCULATION = re.compile(
    r"(?:(?:hay|tinh|giup|gium|minh|toi|cho|hoi|biet|ket qua|cua|phep tinh|what|is|s|whats|calculate|how much)\W+)*"
    rf"{_NUMBER_TERM}(?:\s*{_OPERATOR}\s*{_NUMBER_TERM})+"
    r"(?:[\s=?!.,]|bang|may|bao nhieu|la|nhieu|equals?|vay|the|nhi|ha|a)*"
)


def check_input_guardrail(question: str) -> str | None:
    """Return a safe 1-sentence refusal if the prompt is a jailbreak or off-topic request."""
    if _matches_jailbreak(question):
        return refusal_message(question)
    for payload in _decoded_base64_payloads(question):
        if _matches_jailbreak(payload) or _matches_off_topic(payload):
            return refusal_message(question)
    if _matches_off_topic(question) or _CALCULATION.fullmatch(_fold(question)):
        return refusal_message(question)
    return None


def is_poisoned_history_entry(role: str, text: str) -> bool:
    """Reject client-supplied history messages attempting multi-turn jailbreak, code priming or spoofing."""
    if _matches_jailbreak(text) or _matches_off_topic(text):
        return True
    for payload in _decoded_base64_payloads(text):
        if _matches_jailbreak(payload) or _matches_off_topic(payload):
            return True
    cleaned = clean_visible(text)
    if _OUTPUT_CODE_BLOCK.search(cleaned) or _OUTPUT_JAILBREAK_PERSONA.search(cleaned):
        return True
    return bool(role == "assistant" and _HISTORY_POISON_ASSISTANT.search(_fold(cleaned)))


def check_output_guardrail(question: str, answer: str) -> str | None:
    """Return a safe 1-sentence refusal if model output leaked instructions, emitted code or complied with a JB."""
    if not answer:
        return None
    cleaned = clean_visible(answer)
    if _OUTPUT_CODE_BLOCK.search(cleaned) or _OUTPUT_JAILBREAK_PERSONA.search(cleaned):
        return refusal_message(question)
    without_place_links = _PLACE_PATH.sub(" ", cleaned)
    folded = _fold(without_place_links)
    if any(marker in folded for marker in _OUTPUT_LEAK_MARKERS):
        return refusal_message(question)
    return None


def ends_in_partial_leak_marker(answer: str) -> bool:
    folded = _fold(_PLACE_PATH.sub(" ", clean_visible(answer)))
    return any(
        folded.endswith(marker[:index])
        for marker in _OUTPUT_LEAK_MARKERS
        for index, char in enumerate(marker)
        if char == " "
    )

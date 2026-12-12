"""Safety · place links · normalize model output and preserve caller-visible destinations."""

import re
import unicodedata
from html import unescape

# Matches HTML or Markdown definitions like "<b>" and "[ref]: /path". Skips "[ref]".
_MARKUP = re.compile(r"<[^>]*>|(?m:^[ \t]*\[[^\]\n]+\]:[^\n]*$)")
# Matches "[Cafe](/places/cafe)" and reference links. Skips a bare "[Cafe]".
MARKDOWN_LINK_PATTERN = (
    r"(?P<image>!)?\[(?P<label>[^\[\]\n]*)\]"
    r"(?:\((?P<destination>(?:[^()\n]|\([^()\n]*\))*)\)|\[[^\]\n]*\])"
)
# DNS bounds keep matching linear. A start position may sit after every "." or "-" in prose like "a.a.a.a...", and
# an unbounded "[\w-]+\." chain would rescan the rest of the text from each of them (O(n^2), ReDoS). With at most
# 63 characters per label, 10 labels and 63 scheme characters, each start costs a constant number of steps.
# A longer host keeps its last 10 labels matched, so the part that can be clicked is still stripped.
_LABEL = r"[\w-]{1,63}"
_SCHEME = r"[a-z][a-z0-9+.-]{0,62}"
# A bare path needs an explicit prefix. Slashes inside prose do not make it a URL.
# Matches "https://example.com" and "/places/cafe". Skips "a/b" in prose.
BARE_URL = re.compile(
    rf"(?<![\w/])(?:"
    rf"(?:{_SCHEME}://|(?:https?|javascript|data|vbscript|file|mailto|tel):)"
    r"(?:[^\s()<>\[\]]|\([^()\s<>]*\))+|"
    r"(?:\.{1,2}/|/+|www\.)[^\s),<>\[\]]+|"
    rf"(?:{_LABEL}\.){{1,10}}(?:xn--[\w-]+|[a-z]{{2,63}})\b[^\s),<>\[\]]*)",
    re.IGNORECASE,
)
# Matches "[Cafe](/places/cafe)" or "www.example.com". Skips "Cafe".
LINK_OR_URL = re.compile(rf"{MARKDOWN_LINK_PATTERN}|{BARE_URL.pattern}", BARE_URL.flags)
_URL_END = ".!?;*`"
# Matches each "[" or "*" in a label. Skips ordinary letters like "C".
_LABEL_MARKER = re.compile(r"([\[\]*_`~])")


def clean_links(text: str, allowed: set[str]) -> str:
    # Decode HTML/compatibility forms before checking so output renderers cannot interpret them differently.
    text = unicodedata.normalize("NFKC", unescape(text))
    text = "".join(char for char in text if unicodedata.category(char) != "Cf").replace("\\", "/")

    def keep(match: re.Match[str]) -> str:
        if match["image"]:
            return ""
        if (label := match["label"]) is not None:
            # Check the visible text too. It can contain a bare external URL.
            label = BARE_URL.sub("", label)
            destination = match["destination"]
            return f"[{label}]({destination})" if destination in allowed else label
        return match[0] if match[0].rstrip(_URL_END) in allowed else ""

    # Removing inner markup can expose another link. Each changing pass shortens the text.
    while True:
        updated = LINK_OR_URL.sub(keep, _MARKUP.sub("", text)).strip()
        if updated == text:
            return updated
        text = updated


def clean_label(value: str) -> str:
    return " ".join(clean_links(value, set()).split())


def place_name_pattern(names: list[str]) -> re.Pattern[str]:
    alternatives = "|".join(re.escape(name) for name in names if name)
    # For ["Cafe"], matches "Cafe near me" and skips "Cafeteria". Empty names match nothing.
    name_pattern = rf"(?<!\w)(?:{alternatives})(?!\w)" if alternatives else r"(?!)"
    return re.compile(name_pattern, re.IGNORECASE)


def linked_paths(text: str) -> set[str]:
    return {match[0].rstrip(_URL_END) for match in BARE_URL.finditer(text)}


def place_reference(link: str, name: str) -> str:
    label = _LABEL_MARKER.sub(r"\\\1", name or "Địa điểm")
    return f"[{label}]({link})"

"""词包条目格式兼容：短格式、字典对象、字典字符串。

回归背景：课表词包里混进了 Python 字典的字符串形式
（如 "{'word': 'dog', 'tier': 'T1', 'cam': 'S', 'category': '动物'}"），
旧解析只按 · 切分，没有 · 就整段当成一个词——手机端词包卡片被撑长，
晨间播报也会把整段字典念出来。三个入口（词接口 / 复习派生 / 播报）
统一走 scheduler.parse_word_token，这里逐一验证。
"""
from app import broadcast, scheduler, words


DICT_STR = "{'word': 'dog', 'tier': 'T1', 'cam': 'S', 'category': '动物'}"
DICT_STR_NO_TIER = "{'word': 'happy', 'cam': 'S'}"
JSON_STR = '{"word": "traffic", "tier": "T2", "category": "交通工具"}'


def test_parse_short_format():
    assert scheduler.parse_word_token("banana·T1") == ("banana", "T1")
    assert scheduler.parse_word_token("bean·T1·复现") == ("bean", "T1")
    assert scheduler.parse_word_token("dog") == ("dog", "")


def test_parse_dict_object():
    assert scheduler.parse_word_token({"word": "dog", "tier": "T1"}) == ("dog", "T1")


def test_parse_dict_string_single_quotes():
    assert scheduler.parse_word_token(DICT_STR) == ("dog", "T1")


def test_parse_dict_string_no_tier():
    assert scheduler.parse_word_token(DICT_STR_NO_TIER) == ("happy", "")


def test_parse_json_string():
    assert scheduler.parse_word_token(JSON_STR) == ("traffic", "T2")


def test_parse_malformed_dict_falls_back_to_literal():
    # 不是合法字典字符串时退回到原短格式切分，不抛异常
    assert scheduler.parse_word_token("{not a dict}·T1") == ("{not a dict}", "T1")


def test_words_entry_uses_same_parser():
    assert words.parse_word_token(DICT_STR) == ("dog", "T1")
    assert words.parse_word_token("banana·T1") == ("banana", "T1")


def test_broadcast_clean_words_dict_string():
    result = broadcast._clean_words([
        DICT_STR,
        "banana·T1",
        JSON_STR,
        "dog",
    ])
    # dog 与第一条的 dog 去重；不带整段字典、不带 T1/T2 后缀
    assert result == ["dog", "banana", "traffic"]

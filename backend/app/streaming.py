"""P10：统一的 HTTP Range 解析，避免四个流式接口各写一份。

只负责把 Range 头解析成 (start, end, status_code, total)，
文件校验、分块读取与响应构造仍由各路由负责（类型不同）。
"""
import re
from fastapi import HTTPException

RANGE_RE = re.compile(r"^bytes=(\d*)-(\d*)$")


def parse_range(range_header: str, size: int):
    """返回 (start, end, status_code)。

    - 无 Range：全量 (0, size-1, 200)
    - bytes=a-b：区间（b 可省略，取到末尾）
    - bytes=-N：末尾 N 字节（后缀范围，P10 新增支持）
    - 越界/非法：抛 416
    """
    if size <= 0:
        return 0, 0, 200
    start, end, status_code = 0, size - 1, 200
    if not range_header:
        return start, end, status_code
    m = RANGE_RE.match(range_header.strip())
    if not m:
        raise HTTPException(status_code=416, detail="Range 不合法")
    first, last = m.group(1), m.group(2)
    if not first and not last:
        raise HTTPException(status_code=416, detail="Range 不合法")
    if not first:  # bytes=-N 后缀范围
        n = int(last)
        if n <= 0:
            raise HTTPException(status_code=416, detail="Range 不合法")
        start = max(0, size - n)
        end = size - 1
    else:
        start = int(first)
        end = min(int(last), size - 1) if last else size - 1
        if start >= size or start > end:
            raise HTTPException(status_code=416, detail="Range 不合法")
    return start, end, 206

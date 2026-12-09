"""词级掌握接口：逐词「已会」与任务粒度完全分开。

- GET  /api/words          当天词包 + 每词掌握状态（只读）
- POST /api/words/known    单个词标记已会（幂等）
- DELETE /api/words/known  取消逐词已会（清掉未完成的词级复习）
"""
from datetime import date

from fastapi import APIRouter, HTTPException, Query

from .. import db, words
from ..models import WordKnownIn, WordUnmarkIn

router = APIRouter()


def _require_unlocked(profile_id: str):
    try:
        db.ensure_plan_unlocked(profile_id)
    except db.PlanLockedError as e:
        raise HTTPException(status_code=423, detail=str(e)) from e


@router.get("/api/words")
def words_today(profile_id: str | None = None,
                date: date = Query(default_factory=date.today)):  # noqa: B008
    return words.list_words(profile_id or db.default_profile_id(), date)


@router.post("/api/words/known")
def mark_word_known(body: WordKnownIn):
    _require_unlocked(body.profile_id)
    try:
        return words.mark_known(body.profile_id, body.word, body.date,
                                body.tier, body.source_task_id, body.note)
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e)) from e


@router.delete("/api/words/known")
def unmark_word_known(body: WordUnmarkIn):
    _require_unlocked(body.profile_id)
    try:
        return words.unmark_known(body.profile_id, body.word)
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e)) from e

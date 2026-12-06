"""Tables owned by this service. Only derived data lives here (Invariant 8.3-7, D-06): nothing is an official
rating or attribute and nothing is ever written back to post-service."""

from datetime import datetime

from sqlalchemy import ARRAY, Boolean, DateTime, Double, ForeignKey, Index, Integer, String
from sqlalchemy.orm import DeclarativeBase, Mapped, mapped_column


class Base(DeclarativeBase):
    pass


class CanonicalAspect(Base):
    """A merged aspect: an official attribute (key = attribute id) or a free aspect such as "ổ cắm".

    ``normalized_label`` is unique for free aspects (NULL for official ones), see ``analysis.labels.normalize``.
    """

    __tablename__ = "canonical_aspect"

    aspect_key: Mapped[str] = mapped_column(String(64), primary_key=True)
    label: Mapped[str] = mapped_column(String(255))
    label_embedding: Mapped[list[float] | None] = mapped_column(ARRAY(Double), nullable=True)
    official_attribute_id: Mapped[str | None] = mapped_column(String(255), nullable=True)
    normalized_label: Mapped[str | None] = mapped_column(String(255), nullable=True)

    __table_args__ = (Index("uq_canonical_aspect_normalized_label", "normalized_label", unique=True),)


class ReviewAnalysis(Base):
    """The AI result for one review text; ``content_hash`` (sha256) says which text it was computed from."""

    __tablename__ = "review_analysis"

    review_id: Mapped[str] = mapped_column(String(255), primary_key=True)
    content_hash: Mapped[str] = mapped_column(String(64))
    analyzed_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    provider: Mapped[str] = mapped_column(String(32))
    model: Mapped[str] = mapped_column(String(128))
    embedding: Mapped[list[float] | None] = mapped_column(ARRAY(Double), nullable=True)


class ReviewAspect(Base):
    """One opinion of a review about a canonical aspect, with the quote that proves it."""

    __tablename__ = "review_aspect"

    id: Mapped[str] = mapped_column(String(36), primary_key=True)
    review_id: Mapped[str] = mapped_column(ForeignKey("review_analysis.review_id", ondelete="CASCADE"), index=True)
    aspect_key: Mapped[str] = mapped_column(ForeignKey("canonical_aspect.aspect_key"))
    sentiment: Mapped[float] = mapped_column(Double)
    evidence: Mapped[str] = mapped_column(String(1000))


class UserAspectOverride(Base):
    """The user's "Không đúng" correction for one aspect of their own profile."""

    __tablename__ = "user_aspect_override"

    user_id: Mapped[str] = mapped_column(String(255), primary_key=True)
    aspect_key: Mapped[str] = mapped_column(ForeignKey("canonical_aspect.aspect_key"), primary_key=True)
    hidden: Mapped[bool] = mapped_column(Boolean)


class UserTasteVector(Base):
    """Decay-weighted mean of a user's review embeddings; kept for later recommendation stories."""

    __tablename__ = "user_taste_vector"

    user_id: Mapped[str] = mapped_column(String(255), primary_key=True)
    vector: Mapped[list[float]] = mapped_column(ARRAY(Double))
    review_count: Mapped[int] = mapped_column(Integer)
    computed_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))


class AnalysisClaim(Base):
    """One row = "this review is being analysed right now". The primary key makes the claim atomic."""

    __tablename__ = "analysis_claim"

    review_id: Mapped[str] = mapped_column(String(255), primary_key=True)
    claimed_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))

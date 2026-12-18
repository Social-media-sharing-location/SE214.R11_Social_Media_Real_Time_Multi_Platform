"""Clients · downstream data models · validate place and post responses before tools consume them."""

from typing import Annotated, Any, Literal

from pydantic import BaseModel, ConfigDict, Field, TypeAdapter, ValidationError
from pydantic.alias_generators import to_camel

from app.errors import DataUnavailableError

# Matches "quan-1". Skips "/quan-1" so IDs can be used as single path segments.
_IDENTIFIER_PATTERN = r"^[A-Za-z0-9][A-Za-z0-9_-]{0,254}$"
Identifier = Annotated[str, Field(pattern=_IDENTIFIER_PATTERN)]
Rating = Annotated[float, Field(ge=0, le=5)]
Count = Annotated[int, Field(ge=0)]
CategoryId = Literal["cafe", "restaurant-food", "fashion-store"]


class ServiceData(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True)


class Area(BaseModel):
    id: Identifier
    name: str = Field(max_length=120)


class Place(ServiceData):
    place_id: Identifier
    name: str = Field(max_length=255)
    rating: Rating | None
    review_count: Count
    category_id: Identifier | None = None
    address: str | None = Field(default=None, max_length=400)
    area: Area | None = None
    price_level: Identifier | None = None

    @property
    def link(self) -> str:
        return f"/places/{self.place_id}"


class Location(BaseModel):
    address: str | None = Field(default=None, max_length=400)
    latitude: float | None = Field(default=None, ge=-90, le=90)
    longitude: float | None = Field(default=None, ge=-180, le=180)


class CatalogPlace(Place):
    place_id: Identifier = Field(validation_alias="id")
    category_id: Identifier | None = Field(default=None, validation_alias="primaryCategoryId")
    location: Location | None = None
    business_status: str
    record_status: str
    merged_into_place_id: str | None = None

    def visible_place(self) -> Place | None:
        # BR-37 / BR-40: discovery cards and comparisons include active, unmerged locations only.
        if self.business_status != "ACTIVE" or self.record_status != "ACTIVE" or self.merged_into_place_id:
            return None
        return Place(
            place_id=self.place_id,
            name=self.name,
            rating=self.rating,
            review_count=self.review_count,
            category_id=self.category_id,
            address=self.location.address if self.location else None,
            area=self.area,
            price_level=self.price_level,
        )


class PlacePage(BaseModel):
    content: list[CatalogPlace]


class PlaceRating(ServiceData):
    rating: Rating | None
    n_review: Count


class Attribute(ServiceData):
    attribute_id: Identifier
    name: str = Field(max_length=255)
    average_score: Rating


class PlaceAttributes(BaseModel):
    advantages: list[Attribute]
    disadvantages: list[Attribute]


class PostAuthor(ServiceData):
    id: Identifier
    full_name: str | None = None


class PlacePost(ServiceData):
    post_id: Identifier
    post_type: str
    content: str | None = None
    access_mode: str
    author: PostAuthor | None = None
    permissions: dict[str, bool] = Field(default_factory=dict)


class PlacePosts(BaseModel):
    content: list[PlacePost]


class Review(ServiceData):
    review_id: Identifier
    text: str
    author_name: str | None = None
    place_id: Identifier | None = None


def parse[T](schema: type[T], data: Any) -> T:
    try:
        return TypeAdapter(schema).validate_python(data, strict=True)
    except ValidationError:
        raise DataUnavailableError() from None

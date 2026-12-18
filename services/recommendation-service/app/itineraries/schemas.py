"""Saved itinerary request and response contracts."""

from datetime import datetime
from typing import Annotated
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, model_validator
from pydantic.alias_generators import to_camel

type StopTime = Annotated[str, Field(pattern=r"^(?:[01][0-9]|2[0-3]):[0-5][0-9]$")]


class _Body(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, extra="forbid", strict=True, str_strip_whitespace=True)


class StopInput(_Body):
    activity: str = Field(min_length=1, max_length=60)
    time: StopTime | None
    place_id: str = Field(pattern=r"^[A-Za-z0-9][A-Za-z0-9_-]{0,254}$")


class ItineraryInput(_Body):
    title: str = Field(min_length=1, max_length=120)
    area_name: str = Field(min_length=1, max_length=120)
    starts_near_user: bool = False
    stops: list[StopInput] = Field(min_length=2, max_length=4)

    @model_validator(mode="after")
    def distinct_places(self) -> "ItineraryInput":
        if len({stop.place_id for stop in self.stops}) != len(self.stops):
            raise ValueError("Mỗi điểm dừng phải có một địa điểm khác nhau.")
        return self


class _View(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True)


class StopSnapshot(_View):
    activity: str
    time: StopTime | None
    place_id: str
    name: str
    category_id: str


class StopView(StopSnapshot):
    available: bool | None
    address: str | None = None
    latitude: float | None = None
    longitude: float | None = None
    price_level: str | None = None
    rating: float | None = None


class ItineraryView(_View):
    id: UUID
    title: str
    area_name: str
    starts_near_user: bool = False
    created_at: datetime
    updated_at: datetime
    stops: list[StopView]

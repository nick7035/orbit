from typing import Literal

from pydantic import BaseModel, Field, model_validator


class Item(BaseModel):
    field: str = Field(pattern=r"^(title|costNote|durationNote|workflow|deployNote|envNames|stuckNote|stuckBad|stuckFixed|"
                               r"roles\[[0-9]{1,2}\]\.(role|tool|model|note)|prompts\[[0-9]{1,2}\]\.(body|resultNote)|"
                               r"(setups\[[0-9]{1,2}\]\.)?(name|note|content|url|source))$")
    text: str = Field(max_length=30000)


class Items(BaseModel):
    items: list[Item] = Field(min_length=1, max_length=300)

    @model_validator(mode="after")
    def check_total(self):
        if sum(len(i.text) for i in self.items) > 65000:
            raise ValueError("검사할 글이 너무 길어요")
        return self


class Point(BaseModel):
    field: str
    quote: str
    message: str


class Finding(Point):
    kind: Literal["PERSONAL", "SECRET", "DANGEROUS"]


class Check(BaseModel):
    findings: list[Finding]


class Opinion(BaseModel):
    level: Literal["LOW", "CAUTION", "HIGH"]
    summary: str
    points: list[Point]


class CheckResponse(Check):
    model: str


class OpinionResponse(Opinion):
    model: str

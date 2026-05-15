"""
Pydantic request / response schemas.
"""

from typing import Literal

from pydantic import BaseModel, Field


# ---------------------------------------------------------------------------
# Health
# ---------------------------------------------------------------------------


class HealthResponse(BaseModel):
    status: Literal["ok"] = Field(..., examples=["ok"])
    service: str = Field(..., examples=["Face Match API"])

    model_config = {
        "json_schema_extra": {
            "examples": [{"status": "ok", "service": "Face Match API"}]
        }
    }


# ---------------------------------------------------------------------------
# Version
# ---------------------------------------------------------------------------


class VersionResponse(BaseModel):
    version: str = Field(..., description="Semantic version of the running service.", examples=["1.0.0"])
    model: str = Field(..., description="InsightFace model pack in use.", examples=["buffalo_sc"])
    device: str = Field(..., description="Inference device.", examples=["cpu"])
    threshold: float = Field(
        ...,
        ge=0.0,
        le=1.0,
        description="Active cosine similarity threshold.",
        examples=[0.45],
    )
    allow_multiple_faces: bool = Field(
        ...,
        description="Whether multi-face images are accepted.",
        examples=[False],
    )

    model_config = {
        "json_schema_extra": {
            "examples": [
                {
                    "version": "1.0.0",
                    "model": "buffalo_sc",
                    "device": "cpu",
                    "threshold": 0.45,
                    "allow_multiple_faces": False,
                }
            ]
        }
    }


# ---------------------------------------------------------------------------
# Face Compare
# ---------------------------------------------------------------------------


class CompareResponse(BaseModel):
    match_status: str = Field(
        ...,
        description="'Match' (≥80%), 'Possible Match' (65–79%), or 'No Match' (<65%).",
        examples=["Match"],
    )
    is_match: bool = Field(
        ...,
        description="True only when match_status is 'Match' (similarity ≥ 80%).",
        examples=[True],
    )
    face_similarity_score: float = Field(
        ...,
        ge=0.0,
        le=100.0,
        description="Cosine similarity between the two face embeddings, normalised to [0.0, 100.0].",
        examples=[82.3],
    )
    latency_ms: float = Field(
        ...,
        ge=0.0,
        description="End-to-end wall-clock inference latency in milliseconds.",
        examples=[42.5],
    )

    model_config = {
        "json_schema_extra": {
            "examples": [
                {
                    "match_status": "Match",
                    "is_match": True,
                    "face_similarity_score": 82.3,
                    "latency_ms": 42.5,
                },
                {
                    "match_status": "No Match",
                    "is_match": False,
                    "face_similarity_score": 18.43,
                    "latency_ms": 38.1,
                },
            ]
        }
    }

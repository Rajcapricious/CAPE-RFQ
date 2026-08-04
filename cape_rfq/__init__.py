"""CAPE-RFQ: fiber-level rogue-fiber quantification from 3D instance maps."""

from .core import CapeConfig, analyze_label_map, compute_fiber_metrics
from .classification import classify_rogue_fibers, rogue_fractions
from .integrity_audit import IntegrityAuditConfig, audit_instances
from .reference_direction import (
    angle_between_axes,
    estimate_self_reference_direction,
    normalize_axis,
)

__all__ = [
    "CapeConfig",
    "IntegrityAuditConfig",
    "analyze_label_map",
    "compute_fiber_metrics",
    "classify_rogue_fibers",
    "rogue_fractions",
    "audit_instances",
    "angle_between_axes",
    "estimate_self_reference_direction",
    "normalize_axis",
]


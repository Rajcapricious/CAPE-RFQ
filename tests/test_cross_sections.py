import numpy as np

from cape_rfq import CapeConfig, compute_fiber_metrics
from validation.synthetic_common import draw_straight_fiber


def test_hollow_aligned_fiber_is_not_false_rogue():
    vol = np.zeros((90, 90, 90), dtype=np.uint16)
    draw_straight_fiber(vol, 1, (45, 45, 45), np.array([1.0, 0.0, 0.0]), 60, (6.0, 6.0), (2.5, 2.5))
    coords = np.argwhere(vol == 1).astype(float)
    metrics = compute_fiber_metrics(coords, (1, 0, 0), CapeConfig(min_voxels=1))
    assert metrics["theta_cape_deg"] < 1.0


def test_elliptical_aligned_fiber_is_not_false_rogue():
    vol = np.zeros((90, 90, 90), dtype=np.uint16)
    draw_straight_fiber(vol, 1, (45, 45, 45), np.array([1.0, 0.0, 0.0]), 60, (7.0, 3.0))
    coords = np.argwhere(vol == 1).astype(float)
    metrics = compute_fiber_metrics(coords, (1, 0, 0), CapeConfig(min_voxels=1))
    assert metrics["theta_cape_deg"] < 1.0


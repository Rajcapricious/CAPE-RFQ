import numpy as np

from cape_rfq import CapeConfig, compute_fiber_metrics
from validation.synthetic_common import direction_zyx, draw_straight_fiber


def _coords_for(theta):
    vol = np.zeros((90, 90, 90), dtype=np.uint16)
    draw_straight_fiber(vol, 1, (45, 45, 45), direction_zyx(theta, 0), 60, (3.5, 3.5))
    return np.argwhere(vol == 1).astype(float)


def test_aligned_fiber_has_small_cape_angle():
    metrics = compute_fiber_metrics(_coords_for(0), (1, 0, 0), CapeConfig(min_voxels=1))
    assert metrics["theta_cape_deg"] < 1.0


def test_tilted_straight_fiber_recovers_angle():
    metrics = compute_fiber_metrics(_coords_for(20), (1, 0, 0), CapeConfig(min_voxels=1))
    assert abs(metrics["theta_cape_deg"] - 20.0) < 2.0


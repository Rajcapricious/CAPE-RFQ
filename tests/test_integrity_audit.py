import numpy as np

from cape_rfq import IntegrityAuditConfig, audit_instances
from validation.synthetic_common import draw_straight_fiber


def test_one_voxel_label_is_degenerate():
    vol = np.zeros((30, 30, 30), dtype=np.uint16)
    vol[10, 10, 10] = 1
    audit = audit_instances(vol, config=IntegrityAuditConfig())
    assert audit.loc[0, "integrity_status"] == "degenerate"


def test_repeated_two_cluster_slabs_are_undersegmented():
    vol = np.zeros((80, 80, 80), dtype=np.uint16)
    draw_straight_fiber(vol, 1, (40, 25, 40), np.array([1.0, 0.0, 0.0]), 50, (3.0, 3.0))
    draw_straight_fiber(vol, 1, (40, 55, 40), np.array([1.0, 0.0, 0.0]), 50, (3.0, 3.0))
    audit = audit_instances(vol, config=IntegrityAuditConfig(underseg_gap_voxels=0))
    assert audit.loc[0, "integrity_status"] == "undersegmented_suspect"


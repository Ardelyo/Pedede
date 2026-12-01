from PIL import Image

from pedede_proto.burst import dhash_from_gray9x8, dhash_image, hamming, group_bursts
from pedede_proto.model import MediaItem, TimeSource, Origin


def img(id, t, h, type="image"):
    return MediaItem(id=id, path=f"/m/{id}", type=type, t_ms=t, tz_offset_min=None,
                     time_source=TimeSource.EXIF_OFFSET, origin=Origin.CAMERA, dhash=h)


def test_gradient_hash_is_all_ones():
    assert dhash_from_gray9x8([255 - (i % 9) * 10 for i in range(72)]) == 2**64 - 1


def test_flat_image_hash_is_zero():
    assert dhash_image(Image.new("RGB", (64, 48), (120, 120, 120))) == 0


def test_hamming_counts_bits():
    assert hamming(0b1011, 0) == 3


def test_near_duplicates_within_ten_seconds_group():
    m = group_bursts([img(1, 0, 0), img(2, 4_000, 0b111), img(3, 8_000, 0b1111)])
    assert m == {1: 1, 2: 1, 3: 1}


def test_similar_but_far_apart_in_time_do_not_group():
    assert group_bursts([img(1, 0, 0), img(2, 11_000, 0)]) == {}


def test_different_images_do_not_group():
    assert group_bursts([img(1, 0, 0), img(2, 1_000, 0b1111111)]) == {}


def test_videos_and_missing_hashes_are_ignored():
    assert group_bursts([img(1, 0, None), img(2, 500, None), img(3, 600, 0, type="video"), img(4, 700, 0, type="video")]) == {}


def test_input_order_does_not_matter():
    assert group_bursts([img(2, 4_000, 0b111), img(1, 0, 0)]) == {1: 1, 2: 1}

"""Convert photos to grey PGM exactly the way the app decodes them.

PhotoLoader: BitmapFactory with inSampleSize (power of two, longest side <= 2400),
then EXIF rotation, then GrayImage.fromArgb (0.299/0.587/0.114).

PIL's draft() uses the same libjpeg DCT-scaled decode that BitmapFactory's
inSampleSize uses, so the pixels match rather than merely resemble.
"""
import sys, os, glob
import numpy as np
from PIL import Image, ImageOps

MAX_DIMENSION = 2400


def convert(path, out):
    im = Image.open(path)
    longest = max(im.size)
    n = 1
    while longest // n > MAX_DIMENSION:
        n *= 2
    if n > 1:
        im.draft('RGB', (im.size[0] // n, im.size[1] // n))
    im = ImageOps.exif_transpose(im).convert('RGB')
    a = np.asarray(im, dtype=np.float32)
    g = 0.299 * a[..., 0] + 0.587 * a[..., 1] + 0.114 * a[..., 2]
    g = np.clip(g + 0.5, 0, 255).astype(np.uint8)
    h, w = g.shape
    with open(out, 'wb') as f:
        f.write(b'P5\n%d %d\n255\n' % (w, h))
        f.write(g.tobytes())
    return w, h


if __name__ == '__main__':
    src, dst = sys.argv[1], sys.argv[2]
    os.makedirs(dst, exist_ok=True)
    files = sorted(glob.glob(os.path.join(src, '**', '*.jpg'), recursive=True))
    sizes = {}
    for p in files:
        name = os.path.splitext(os.path.basename(p))[0] + '.pgm'
        w, h = convert(p, os.path.join(dst, name))
        sizes[(w, h)] = sizes.get((w, h), 0) + 1
    print('%d photos -> %s' % (len(files), dst))
    for s, c in sorted(sizes.items()):
        print('  %dx%d : %d' % (s[0], s[1], c))

# Usage:
#   python3 tools/photos_to_pgm.py <folder of .jpg> <output folder>
#   ./gradlew :app:testDebugUnitTest --tests '*StudyTest*' -Dhandcal.replay=<output folder>
#
# The resolution matters. PhotoLoader decodes with inSampleSize, a power of two, so a
# 3072x4080 phone photo reaches the detector at 1536x2040 - not at 1807x2400, which is what
# scaling straight to MAX_DIMENSION would give. Feeding the tests the wrong size makes them
# measure something the phone never sees. PhoneParityTest checks the two agree.

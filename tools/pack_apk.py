"""Append classes.dex + native libs to the aapt2-linked APK (same as build.sh step 6)."""
import os
import sys
import zipfile

apk, dex, out, abis = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4].split()
with zipfile.ZipFile(apk, "a", zipfile.ZIP_DEFLATED) as z:
    z.write(dex, "classes.dex")
    print("  + classes.dex")
    for abi in abis:
        d = os.path.join(out, "jni", abi)
        if not os.path.isdir(d):
            continue
        for name in sorted(os.listdir(d)):
            if name.endswith(".so"):
                z.write(os.path.join(d, name), "lib/%s/%s" % (abi, name))
                print("  + lib/%s/%s" % (abi, name))

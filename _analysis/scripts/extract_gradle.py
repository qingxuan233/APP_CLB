import zipfile, sys, os
sys.stdout.reconfigure(encoding="utf-8")
z = zipfile.ZipFile("D:/CODE/磁力播/_build/gradle-gh.zip")
z.extractall("D:/CODE/磁力播/_build/gradle")
print("entries", len(z.namelist()), "root", z.namelist()[0].split("/")[0])

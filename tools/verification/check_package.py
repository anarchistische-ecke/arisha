#!/usr/bin/env python3
"""Verify the backend-only gate JAR against frozen source; no runtime images."""
import argparse
import json
from pathlib import Path
import sys

sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'operations'))
from release_build import inspect_jar, runtime_contract


def check(jar,source_evidence):
    source=json.loads(Path(source_evidence).read_text())
    resources,classes=runtime_contract(source)
    # The ordinary gate builds the backend before frontend/dist and serves that
    # separately to browser tests. Docker build/preflight require the complete
    # packaged frontend map; this backend-only JAR must contain no static assets.
    digest=inspect_jar(Path(jar),{},source)
    return {'result':'PASS','scope':'BACKEND_GATE_JAR_SOURCE_RESOURCES_AND_CLASS_MEMBERSHIP',
            'runtimeResources':len(resources),'topLevelClasses':len(classes),
            'packagedStaticFiles':0,'jarSha256':digest,'runtimeImagesAccessed':False}


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jar',type=Path,required=True)
    parser.add_argument('--source-evidence',type=Path,required=True)
    args=parser.parse_args();print(json.dumps(check(args.jar,args.source_evidence)))


if __name__=='__main__':main()

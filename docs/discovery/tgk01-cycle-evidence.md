# TGK01 cycle evidence

Arisha's comparison ZIP can be compared directly to the output of the
pinned Java generator. Use a separate evidence directory for each
production reporting cycle. Keep the original TXT files and Arisha ZIP
as downloaded.

## Collect one cycle

1. Follow the [reference-run request](phase0/reference-run-request.md)
   to retain the installed generator build identity, effective non-secret
   output settings, independently selected helper rows, source snapshot
   and redacted run log. Record the archive rows needed for the period.
   Both runs must read the same source state.
2. Run the reference generator and Arisha for the same inclusive dates and
   equipment selection. Use the same output settings in Arisha. Store
   hashes of the original reference files before moving them. For
   colliding reference filenames, preserve each file in a separate
   directory from a single-device reference run. Keep the exact original
   name as the final path component.
3. Prepare a private cycle input using the
   [example](tgk01-cycle-input.example.json). Its IDs and hashes are
   placeholders. Declare one item per expected TGK01 helper selection
   ID, including the equipment ID, scheme and exact reference filename.
   For a reference file, supply its relative path and SHA-256. For an
   expected reference failure, record the corresponding Arisha error
   code and keep the reference failure in the redacted run log. Verify the
   cause in both systems when reviewing a matched error code.
4. Copy the candidate run ID, profile ID and inputs digest from the Arisha
   run receipt. Copy the ZIP SHA-256 from the receipt or the
   `X-Artifact-SHA256` download header. For an automatic run, also declare
   `scheduleId` and the original UTC `scheduledFor`. Set the source
   snapshot, reference build and reference log hashes from the retained
   originals. Include the effective settings used on both sides.

Store only the declared TXT files in the reference directory. Keep the
snapshot, log, input and comparison output outside that directory.

## Compare the retained files

```sh
python3 tools/discovery/compare_tgk01_bundle.py \
  /restricted/cycle/input.json /restricted/cycle/reference \
  /restricted/cycle/arisha.zip --output /restricted/cycle/comparison.json \
  --source-snapshot /restricted/cycle/source-snapshot.sql \
  --reference-build /restricted/cycle/reference.jar \
  --reference-log /restricted/cycle/reference.log
```

Exit status 0 means every declared selection matched the expected bytes
or error code. Exit status 1 means the comparison found a difference
such as a changed value, identity, filename or outcome. Exit status 2
means invalid evidence or invalid report structure. The command writes a
new private result and preserves existing cycle reports. It
compares the embedded manifest and individual file hashes before
reporting a match.

Supply all three retained evidence files together. The comparison records their
verified SHA-256 values under `retainedEvidenceSha256`. A missing, nonregular,
or changed file stops comparison before it writes a result. Comparisons without
these three flags still check the report outputs and declared hashes.

For each production cycle, confirm that both generators read the retained
snapshot, that the build and redacted log came from that run, and that the
selection covers the supported production combinations. The digest check
establishes byte integrity for the supplied evidence files.

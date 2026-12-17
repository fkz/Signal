For each `NNNN-name.patch`, put changes to existing upstream files in the patch
and new files under `NNNN/` using their upstream paths. For example,
`0006/app/src/main/res/layout/audio_transcript.xml` becomes
`app/src/main/res/layout/audio_transcript.xml` in Signal.

`scripts/prepare.sh` applies the patch, then adds the optional directory's
files before proceeding to the next patch. Existing targets cause an error.

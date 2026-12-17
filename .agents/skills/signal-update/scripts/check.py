import json, re, subprocess, urllib.request, pathlib, sys
def version(tag):
    if not re.fullmatch(r'v[0-9]+\.[0-9]+\.[0-9]+', tag):
        raise ValueError(tag)
    return tuple(map(int, tag[1:].split('.')))
def check(lock, release):
    old,commit,rev,source_hash,maven_hash=lock.splitlines()
    for name, digest in [('source', source_hash), ('Maven', maven_hash)]:
        if not re.fullmatch(r'sha256-[A-Za-z0-9+/]{43}=', digest):
            raise ValueError(f'invalid {name} hash')
    if not re.fullmatch('[a-f0-9]{40}',commit) or not 1<=int(rev)<=99: raise ValueError('invalid lock')
    if release['draft'] or release['prerelease'] or not release['published_at']: raise ValueError('unreleased')
    tag=release['tag_name']
    print(old,'->',tag)
    return version(tag)>version(old)
if __name__=='__main__':
    with urllib.request.urlopen('https://api.github.com/repos/signalapp/Signal-Android/releases/latest',timeout=25) as r:
        release=json.load(r)
    if check(pathlib.Path(sys.argv[1]).read_text(),release):
        tag=release['tag_name']
        ref='refs/tags/'+tag
        rows=subprocess.check_output(['git','ls-remote','--exit-code','https://github.com/signalapp/Signal-Android.git',ref,ref+'^{}'],text=True)
        refs={k:v for v,k in (row.split() for row in rows.splitlines())}
        sha=refs.get(ref+'^{}',refs[ref])
        if not re.fullmatch('[a-f0-9]{40}',sha): raise ValueError('unexpected commit')
        print('Update',tag,sha)
    else: print('No newer stable release available')

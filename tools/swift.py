"""Extract only the 2.0.5 Swift app from the supplied sparrow 5.15.4 OTA. Never opens block devices."""
from pathlib import Path
from zipfile import ZipFile,ZIP_STORED
import bz2,ctypes,hashlib,io,lzma,re,struct,subprocess,sys,tempfile

SWIFT_SHA='948181c9aff45b1c11cd23e39229588c6f48118c5acce279f6d3440d32dc78fa'

def integer(f):
    result=0
    for shift in range(0,64,7):
        c=f.read(1)[0];result|=(c&127)<<shift
        if c<128:return result
    raise ValueError('invalid varint')

def fields(raw,n):
    f=io.BytesIO(raw)
    while f.tell()<len(raw):
        tag=integer(f)
        if tag&7==0:value=integer(f)
        elif tag&7==2:value=f.read(integer(f))
        else:raise ValueError('unsupported protobuf field')
        if tag>>3==n:yield value

def one(raw,n,default=None):return next(fields(raw,n),default)

def extract(ota,destination):
    if destination.exists() and hashlib.sha256(destination.read_bytes()).hexdigest()==SWIFT_SHA:return
    if not ota.is_file():raise ValueError('regular OTA file required')
    lz4=ctypes.CDLL('liblz4.so.1').LZ4_decompress_safe_partial
    with ZipFile(ota) as z, open(ota,'rb') as f, tempfile.TemporaryDirectory() as work:
        if b'post-build=Pico/sparrow/sparrow:14/UKQ1.240321.001/1769174929:' not in z.read('META-INF/com/android/metadata'):
            raise ValueError('Expected original sparrow 5.15.4')
        info=z.getinfo('payload.bin')
        assert info.compress_type==ZIP_STORED
        f.seek(info.header_offset)
        a,b=struct.unpack_from('<HH',f.read(30),26)
        f.seek(a+b,1)
        magic,version,size,signature=struct.unpack('>4sQQI',f.read(24))
        assert magic==b'CrAU' and version==2 and size<1<<24
        meta=f.read(size);base=f.tell()+signature
        system=next(x for x in fields(meta,13) if one(x,1)==b'system')
        image=Path(work,'sparse.img')
        # Fixed range set covers the root, directory entries, inode and compressed app extents.
        ranges=[(n*32,n*32+16384) for n in (0,65578922,65451131,113332864)]+[(3540185088,3626651648)]
        with image.open('wb') as out:
            out.truncate(one(one(system,7),1))
            for op in fields(system,8):
                if one(op,1) in (6,7):continue
                extents=[(one(e,1)*4096,one(e,2)*4096) for e in fields(op,6)]
                if not any(x<hi and x+n>lo for x,n in extents for lo,hi in ranges):continue
                f.seek(base+one(op,2,0)); data=f.read(one(op,3))
                if hashlib.sha256(data).digest()!=one(op,8):raise ValueError('invalid OTA block')
                data={0:lambda d:d,1:bz2.decompress,8:lzma.decompress}[one(op,1)](data)
                for x,n in extents:
                    out.seek(x);out.write(data[:n]);data=data[n:]
                assert not data
        mapping=subprocess.check_output(['dump.erofs','--path=/system/priv-app/PvrSwift/PvrSwift.apk','-e',image],
                                        stderr=subprocess.DEVNULL,text=True)
        target=Path(work,'PvrSwift.apk')
        with image.open('rb') as inp,target.open('wb') as apk:
            for line in mapping.splitlines():
                if '..' not in line:continue
                _,lo,hi,length,offset,end,n=map(int,re.findall(r'\d+',line))
                assert apk.tell()==lo and 0<length<=1048576, (line,apk.tell())
                inp.seek(offset);chunk=inp.read(n)
                if length>n:
                    chunk=chunk.lstrip(b'\0')
                    buf=ctypes.create_string_buffer(length)
                    if lz4(chunk,buf,len(chunk),length,length)!=length:raise ValueError('damaged EROFS cluster')
                    chunk=buf.raw
                apk.write(chunk[:length])
        data=target.read_bytes()
        if hashlib.sha256(data).hexdigest()!=SWIFT_SHA:raise ValueError('unexpected Swift input')
        destination.write_bytes(data)

if __name__=='__main__':extract(Path(sys.argv[1]),Path(sys.argv[2]))

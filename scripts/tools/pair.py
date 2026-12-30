# usage: pair.py out.png shot=approved ... ; app picture, approved picture, and their difference, side by side at 390 wide
import sys
from PIL import Image,ImageChops
W,H=585,1266; R='scripts/out/identity-build/'; rows=[]
for p in sys.argv[2:]:
    a,b=p.split('='); x=Image.open(f'{R}pics/{a}.png').convert('RGB').resize((W,H),Image.LANCZOS); y=Image.open(f'docs/design/identity/approved/{b}.jpg').convert('RGB').resize((W,H),Image.LANCZOS)
    rows+=[x,y,ImageChops.invert(ImageChops.difference(x,y))]
s=Image.new('RGB',((W+10)*len(rows),H),'#888')
for i,x in enumerate(rows): s.paste(x,(i*(W+10),0))
s.save(sys.argv[1])

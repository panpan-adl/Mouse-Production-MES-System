"""Geometry relative to actual photo pixels, NOT an occlusion detector."""
import numpy as np
def check_bounds(box, points, bounds):
    x,y,w,h=map(float,box)
    l,t,r,b=map(float,bounds)
    margin=max(2.,min(w,h)*.02)
    p=np.asarray(points)
    if not np.isfinite([x,y,w,h,l,t,r,b]).all() or not np.isfinite(p).all():
        return '面部定位不稳定，请更换照片。'
    if w<=0 or h<=0 or x<l+margin or y<t+margin or x+w>r-margin or y+h>b-margin or np.any(p[:,0]<l+margin) or np.any(p[:,0]>r-margin) or np.any(p[:,1]<t+margin) or np.any(p[:,1]>b-margin):
        return '面部贴近照片边缘或显示不完整，请更换完整面部入镜、四周留有适当空白的照片。'
    return None

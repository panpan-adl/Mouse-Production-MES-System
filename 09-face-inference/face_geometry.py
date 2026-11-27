"""Reject incomplete/off-guide detections before identity or PAD inference."""
import numpy as np

def check_face_geometry(row, width, height):
    x,y,w,h=map(float,row[:4])
    if not np.isfinite(row).all() or w<=0 or h<=0:
        return '面部定位不稳定，请正对镜头重新采集。'
    if x<0 or y<0 or x+w>width or y+h>height:
        return '面部未完整入镜，请调整距离，将整个面部放入圆圈内。'
    points=np.asarray(row[4:14]).reshape(5,2)
    # Match the circular preview (30% horizontal, 40% vertical in a 4:3 frame).
    normalized=(points/np.array([width,height])-.5)/np.array([.30,.40])
    if np.any(np.sum(normalized**2,axis=1)>0.96**2):
        return '面部偏离扫描区域，请将眼睛、鼻子和嘴巴完整放入圆圈内。'
    if np.any(points[:,0]<x) or np.any(points[:,0]>x+w) or np.any(points[:,1]<y) or np.any(points[:,1]>y+h):
        return '面部关键点不完整，请将整个面部放入圆圈内。'
    return None
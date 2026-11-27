import unittest
from face_geometry import check_face_geometry
class GeometryTest(unittest.TestCase):
 def test_center_complete(self):
  self.assertIsNone(check_face_geometry([230,130,180,240,275,210,365,210,320,250,290,300,350,300,.95],640,480))
 def test_partial_and_off_circle(self):
  self.assertIsNotNone(check_face_geometry([230,380,180,240,275,410,365,410,320,450,290,500,350,500,.95],640,480))
  self.assertIsNotNone(check_face_geometry([80,250,180,200,100,280,180,280,140,320,110,380,170,380,.95],640,480))
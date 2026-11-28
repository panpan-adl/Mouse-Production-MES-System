import unittest
from photo_completeness import check_bounds
class BoundsTest(unittest.TestCase):
 def test_complete(self):
  self.assertIsNone(check_bounds((200,120,180,240),[(250,180),(300,320)],(100,0,540,480)))
 def test_bottom_cut_and_padding(self):
  self.assertIsNotNone(check_bounds((200,120,180,240),[(250,180),(300,320)],(100,0,540,300)))
  self.assertIsNotNone(check_bounds((80,120,180,240),[(120,180)],(100,0,540,480)))
 def test_predicted_mouth_beyond_photo(self):
  self.assertIsNotNone(check_bounds((200,100,180,180),[(250,310)],(100,0,540,300)))